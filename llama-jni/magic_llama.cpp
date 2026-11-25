// llama.cpp 를 대화 한 턴 단위로 쓰는 JNI 층. 짝이 되는 Kotlin 쪽은 agent-core 의 LlamaNative 다.
//
// 글은 모두 UTF-8 바이트 배열로 주고받는다. JNI 의 문자열 함수는 이모지를 변형 UTF-8 로 바꿔서
// PC(JVM)와 안드로이드(ART)의 결과가 달라지고, 토크나이저가 잘못된 바이트를 받는다.
//
// KV 캐시에 들어 있는 토큰 열을 기억해 두고, 다음 턴의 입력과 앞부분이 같으면 그만큼은 다시 계산하지 않는다.

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <memory>
#include <set>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "sampling.h"
#include "speculative.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOG_TAG "MagicLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) ((void) 0)
#define LOGE(...) (fprintf(stderr, __VA_ARGS__), fprintf(stderr, "\n"))
#endif

namespace {

// prepare() 가 돌려주는 오류. Kotlin 쪽 LlamaNative 의 상수와 같아야 한다.
constexpr int ERR_OVERFLOW = -1; // 입력이 컨텍스트에 들어가지 않는다
constexpr int ERR_TEMPLATE = -2; // 채팅 템플릿 적용 실패
constexpr int ERR_ABORTED  = -3; // cancel() 로 멈춤
constexpr int ERR_DECODE   = -4; // 추론 실패

// 생성할 자리로 남겨 두는 최소 토큰 수. 입력이 이것만 남기고 꽉 차면 넘친 것으로 본다.
constexpr int MIN_ROOM = 16;

// 초안 컨텍스트가 한 번에 받는 토큰 수. 초안은 토큰 하나씩 찍는다.
constexpr int DRAFT_BATCH = 16;

// decide() 가 판단 프롬프트를 올리는 시퀀스. 대화는 0 번을 쓰므로 판단을 해도 대화의 KV 캐시는 그대로 남는다.
constexpr llama_seq_id DECIDE_SEQ = 1;

struct Session {
    llama_model *             model = nullptr;
    llama_context *           ctx   = nullptr;
    common_chat_templates_ptr tmpls;
    common_batch              batch;
    common_sampler *          smpl = nullptr;

    std::unique_ptr<common_chat_session> chat;
    std::set<llama_token>                preserved; // 답을 해석하는 데 필요해 글자로 내보내야 하는 특수 토큰
    std::vector<std::string>             stops;
    std::string                          device; // 비어 있으면 CPU

    // 초안 모델(MTP). 작은 모델이 다음 토큰 몇 개를 미리 찍고, 본 모델이 그것을 한 번에 확인한다.
    // 본 모델이 뽑았을 토큰과 같은 것만 받아들이므로 답은 초안 없이 만든 것과 같은 분포에서 나온다.
    llama_model *             draft_model = nullptr;
    llama_context *           ctx_dft     = nullptr;
    common_speculative *      spec        = nullptr;
    common_params_speculative spec_params;
    int                       n_draft     = 0;     // 한 번에 찍는 초안 토큰 수의 상한
    float                     draft_p_min = 0.0f;
    bool                      have_last   = false; // id_last 를 뽑았다(아직 KV 캐시에는 없다)
    llama_token               id_last     = 0;
    std::deque<llama_token>   ready;               // 확인이 끝나 내보낼 차례를 기다리는 토큰
    llama_tokens              draft;
    int                       drafted     = 0;     // 이번 턴에 초안으로 찍은 토큰 수
    int                       accepted    = 0;     // 그중 본 모델이 받아들인 수

    std::vector<llama_token> kv; // KV 캐시에 들어 있는 토큰 열
    std::string              raw;     // 이번 턴에 만든 글(생각 포함)
    std::string              content; // 그중 사용자에게 보일 답

    std::atomic<bool> abort{false};
    int               n_batch   = 512;
    int               reused    = 0;
    int               generated = 0;
    int               max_out   = 0;
    bool              done      = true;
    bool              warned_no_reuse = false;
    bool              decisions = false; // 판단용 시퀀스(DECIDE_SEQ)를 따로 둔 컨텍스트인지
    bool              decision_only = false; // 결정 모델을 읽으려고 만든 컨텍스트인지(createDecisionContext)
};

bool abort_cb(void * data) { return static_cast<Session *>(data)->abort.load(); }

std::string bytes(JNIEnv * env, jbyteArray a) {
    if (a == nullptr) return {};
    const jsize n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a != nullptr && !s.empty()) env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

// 끝에 걸린, 아직 다 나오지 않은 UTF-8 글자의 바이트 수. 한글 한 글자가 토큰 둘로 나뉘어 나올 수 있다.
size_t incomplete_tail(const std::string & s) {
    const size_t n = s.size();
    for (size_t back = 1; back <= 4 && back <= n; back++) {
        const unsigned char c = static_cast<unsigned char>(s[n - back]);
        if ((c & 0xC0) == 0x80) continue; // 이어지는 바이트
        size_t need = 1;
        if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return need > back ? back : 0;
    }
    return 0;
}

ggml_type kv_type(int code) {
    switch (code) {
        case 1: return GGML_TYPE_Q8_0;
        case 2: return GGML_TYPE_Q4_0;
        default: return GGML_TYPE_F16;
    }
}

// 초안 쪽 컨텍스트는 본 컨텍스트의 KV 캐시를 빌려 쓴다. 본 컨텍스트보다 먼저 치운다.
void free_draft_context(Session * s) {
    if (s->spec != nullptr) common_speculative_free(s->spec);
    s->spec = nullptr;
    if (s->ctx_dft != nullptr) llama_free(s->ctx_dft);
    s->ctx_dft = nullptr;
}

void free_session(Session * s) {
    if (s == nullptr) return;
    if (s->smpl != nullptr) common_sampler_free(s->smpl);
    s->chat.reset();
    s->tmpls.reset();
    s->batch = common_batch();
    free_draft_context(s);
    if (s->ctx != nullptr) llama_free(s->ctx);
    if (s->draft_model != nullptr) llama_model_free(s->draft_model);
    if (s->model != nullptr) llama_model_free(s->model);
    delete s;
}

// llama.cpp 가 컨텍스트를 만들며 알려 주는 KV 캐시 버퍼 크기의 합(바이트). kvBytesPerToken() 이 재는 동안에만 쓴다.
std::atomic<int64_t> g_kv_bytes{0};

void log_cb(enum ggml_log_level level, const char * text, void *) {
    if (level == GGML_LOG_LEVEL_INFO) {
        // "llama_kv_cache:   HTP0 KV buffer size =   123.45 MiB"
        static const char mark[] = "KV buffer size =";
        const char * at = strstr(text, mark);
        if (at != nullptr) g_kv_bytes += static_cast<int64_t>(strtod(at + sizeof(mark) - 1, nullptr) * 1024.0 * 1024.0);
        // 가중치와 버퍼가 어느 장치에 얼마나 올라갔는지는 남긴다. 가속 장치에서 메모리가 모자랄 때 볼 것이 이것뿐이다.
        const char * size = strstr(text, "buffer size =");
        // CPU 로 올리면 텐서마다 0.0x MiB 짜리 줄이 수백 개 나온다. 그런 줄은 버린다.
        if (size != nullptr ? strtod(size + 13, nullptr) >= 1.0 : strstr(text, "offloaded") != nullptr) LOGI("%s", text);
        return;
    }
    // CONT(이어 쓰는 줄)는 ERROR 보다 큰 값이라 같다고 비교한다. 아니면 모델을 올릴 때 찍는 점까지 오류로 나온다.
    if (level == GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
#ifdef __ANDROID__
    else if (level == GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
#endif
}

llama_context_params context_params(Session * s, int n_ctx, int n_batch, int n_threads, int kv) {
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx   = static_cast<uint32_t>(n_ctx);
    cp.n_batch = cp.n_ubatch = static_cast<uint32_t>(n_batch);
    // 가속 장치의 계산 버퍼는 한 번에 계산하는 토큰 수에 비례한다. Galaxy S25 Ultra 의 Gemma 4 E4B 에서 512 → 256 으로
    // NPU 는 704MB → 264MB 로 줄고 입력 처리 속도는 그대로였다. GPU 는 590MB → 295MB 에 속도가 10% 쯤 내려간다.
    if (!s->device.empty()) cp.n_ubatch = std::min<uint32_t>(cp.n_ubatch, 256);
    cp.n_threads = cp.n_threads_batch = n_threads;
    cp.type_k = cp.type_v = kv_type(kv);
    // 양자화한 V 캐시는 플래시 어텐션에서만 돈다.
    if (kv != 0) cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cp.abort_callback      = abort_cb;
    cp.abort_callback_data = s;
    cp.no_perf             = true;
    // 한 번에 확률을 구하는 자리의 수. 기본값은 배치 크기라서, 어휘가 26만 개인 Gemma 는 출력층 버퍼만 수백 MB 를 잡는다.
    // 입력은 마지막 토큰 하나만, 초안을 확인할 때는 [직전 토큰, 초안...] 만큼만 구한다(llama.cpp 서버와 같은 값).
    cp.n_outputs_max = static_cast<uint32_t>(s->draft_model != nullptr ? s->n_draft + 1 : 1);
    if (s->decisions) {
        // 시퀀스를 나누면 llama.cpp 가 컨텍스트를 시퀀스 수로 쪼갠다. 한 버퍼를 같이 쓰게 해서 대화가 n_ctx 전체를 쓰고,
        // 판단은 남은 자리를 잠깐 빌렸다 돌려준다.
        cp.n_seq_max  = 2;
        cp.kv_unified = true;
        // llama.cpp 는 시퀀스마다 출력 자리를 적어도 하나씩 잡는다. 시퀀스 하나가 쓰는 자리 수는 그대로 둔다.
        cp.n_outputs_max_per_seq = cp.n_outputs_max;
        cp.n_outputs_max         = std::max<uint32_t>(cp.n_outputs_max, 2);
    }
    return cp;
}

// [from, tokens.size()) 를 n_batch 씩 처리한다. 마지막 토큰에서만 다음 토큰의 확률을 구한다.
int decode_from(Session * s, const std::vector<llama_token> & tokens, size_t from) {
    for (size_t i = from; i < tokens.size(); i += static_cast<size_t>(s->n_batch)) {
        if (s->abort.load()) return ERR_ABORTED;
        const size_t end = std::min(tokens.size(), i + static_cast<size_t>(s->n_batch));
        s->batch.clear();
        for (size_t j = i; j < end; j++) s->batch.add(tokens[j], static_cast<llama_pos>(j), 0, j + 1 == tokens.size());
        const int ret = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch.get());
        if (ret != 0) return s->abort.load() ? ERR_ABORTED : ERR_DECODE;
        // 초안 모델은 입력의 마지막 토큰에서 나온 본 모델의 속 상태를 받아 시작한다.
        if (s->spec != nullptr && !common_speculative_process(s->spec, s->batch)) return ERR_DECODE;
    }
    return 0;
}

void reset_memory(Session * s) {
    llama_memory_clear(llama_get_memory(s->ctx), true);
    s->kv.clear();
}

// 모델 파일의 "<arch>.decision.<name>". 없으면 빈 글. 결정 모델(글을 만들지 않고 답 토큰의 로짓만 내는 모델)에만 있다.
std::string decision_meta(const llama_model * model, const std::string & name) {
    char arch[64];
    if (llama_model_meta_val_str(model, "general.architecture", arch, sizeof(arch)) < 0) return {};
    char val[128];
    const std::string key = std::string(arch) + ".decision." + name;
    if (llama_model_meta_val_str(model, key.c_str(), val, sizeof(val)) < 0) return {};
    return val;
}

// 초안 컨텍스트를 본 컨텍스트에 붙인다. 못 붙이면 초안 없이 돈다.
void attach_draft(Session * s, int n_threads, int kv) {
    if (s->draft_model == nullptr || s->n_draft <= 0) return;
    try {
        llama_context_params cp = context_params(s, static_cast<int>(llama_n_ctx(s->ctx)), DRAFT_BATCH, n_threads, kv);
        cp.ctx_type  = LLAMA_CONTEXT_TYPE_MTP;
        cp.n_outputs_max = 1;
        cp.n_rs_seq  = 0;
        cp.n_seq_max = 1; // 초안은 대화 시퀀스에만 붙는다
        cp.ctx_other = s->ctx;
        s->ctx_dft = llama_init_from_model(s->draft_model, cp);
        if (s->ctx_dft == nullptr) throw std::runtime_error("draft context init failed");

        s->spec_params = common_params_speculative();
        s->spec_params.types                  = { COMMON_SPECULATIVE_TYPE_DRAFT_MTP };
        s->spec_params.draft.ctx_tgt          = s->ctx;
        s->spec_params.draft.ctx_dft          = s->ctx_dft;
        s->spec_params.draft.n_max            = s->n_draft;
        s->spec_params.draft.p_min            = s->draft_p_min;
        // 초안 모델의 26만 개 확률을 CPU 로 가져오지 않고, 고르는 일까지 장치에서 한다. 장치가 못 하면 llama.cpp 가 CPU 로 돌린다.
        s->spec_params.draft.backend_sampling = true;
        s->spec = common_speculative_init(s->spec_params, 1);
        if (s->spec == nullptr) throw std::runtime_error("speculative init failed");
        LOGI("draft attached n_draft=%d p_min=%.2f", s->n_draft, s->draft_p_min);
    } catch (const std::exception & e) {
        LOGE("draft: %s", e.what());
        free_draft_context(s);
    }
}

// 초안을 찍고 본 모델로 확인해, 받아들인 토큰들을 ready 에 넣는다. 처음에는 입력 끝에서 토큰 하나를 뽑기만 한다.
// 추론이 깨지거나 멈췄으면 false.
bool speculate(Session * s) {
    if (!s->have_last) {
        s->id_last = common_sampler_sample(s->smpl, s->ctx, -1);
        common_sampler_accept(s->smpl, s->id_last, true);
        s->have_last = true;
        s->ready.push_back(s->id_last);
        return true;
    }

    // id_last 는 이미 내보냈고 아직 계산하지 않았다. 그 뒤를 초안 모델이 찍는다.
    const auto pos0 = static_cast<llama_pos>(s->kv.size());
    const int  room = std::min(static_cast<int>(llama_n_ctx(s->ctx)) - static_cast<int>(pos0) - 2, s->max_out - s->generated - 1);
    s->draft.clear();
    if (room > 0) {
        auto & dp   = common_speculative_get_draft_params(s->spec, 0);
        dp          = common_speculative_draft_params();
        dp.drafting = true;
        dp.n_max    = std::min(room, s->n_draft);
        dp.pos0     = pos0;
        dp.id_last  = s->id_last;
        dp.prompt   = &s->kv;
        dp.result   = &s->draft;
        common_speculative_draft(s->spec);
        if (static_cast<int>(s->draft.size()) > room) s->draft.resize(static_cast<size_t>(room));
    }

    // 본 모델이 [id_last, 초안...] 을 한 번에 계산한다. 자리마다 다음 토큰의 확률이 나온다.
    s->batch.clear();
    s->batch.add(s->id_last, pos0, 0, true);
    for (size_t i = 0; i < s->draft.size(); i++) s->batch.add(s->draft[i], pos0 + 1 + static_cast<llama_pos>(i), 0, true);
    if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch.get()) != 0) {
        // 멈춘 것이 아니라 추론이 깨진 것이면 KV 캐시를 믿을 수 없다.
        if (!s->abort.load()) reset_memory(s);
        return false;
    }
    if (!common_speculative_process(s->spec, s->batch)) {
        reset_memory(s);
        return false;
    }

    // 자리마다 본 모델의 샘플러로 뽑아, 초안과 같은 동안만 받아들인다. 마지막 하나는 늘 본 모델이 뽑은 토큰이다.
    const auto ids = common_sampler_sample_and_accept_n(s->smpl, s->ctx, s->draft);
    const size_t n_ok = ids.size() - 1;
    common_speculative_accept(s->spec, 0, static_cast<uint16_t>(n_ok));
    s->drafted  += static_cast<int>(s->draft.size());
    s->accepted += static_cast<int>(n_ok);

    s->kv.push_back(s->id_last);
    s->kv.insert(s->kv.end(), ids.begin(), ids.begin() + static_cast<std::ptrdiff_t>(n_ok));
    // 받아들이지 않은 초안은 KV 캐시에서 지운다.
    llama_memory_seq_rm(llama_get_memory(s->ctx), 0, static_cast<llama_pos>(s->kv.size()), -1);

    s->id_last = ids.back();
    s->ready.insert(s->ready.end(), ids.begin(), ids.end());
    return true;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL Java_com_magicconch_survival_llm_LlamaNative_init(JNIEnv * env, jclass, jbyteArray backend_dir) {
    llama_log_set(log_cb, nullptr);
    const std::string dir = bytes(env, backend_dir);
    // 안드로이드는 CPU 변형(libggml-cpu-*.so)을 따로 싣는다. 기기의 명령어에 맞는 것을 여기서 고른다.
    if (!dir.empty()) ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
}

// 가속 백엔드(libmagicaccel-*.so) 하나를 올린다. 올리면서 장치를 찾으므로, 맞지 않는 기기에서는 여기서 실패한다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_loadBackend(JNIEnv * env, jclass, jbyteArray path) {
    const std::string p = bytes(env, path);
#ifdef __ANDROID__
    // 초안을 확인하는 배치는 출력층(26만 어휘)을 2~4 자리만큼 계산한다. Adreno 는 이 스위치가 꺼져 있으면 16 자리용 커널로
    // 돌려 한 번에 250ms 가 넘게 걸린다(S25 Ultra). 켜면 4 자리까지는 전용 커널을 쓴다. OpenCL 백엔드가 처음 올라올 때 한 번 읽는다.
    setenv("GGML_OPENCL_Q6_K_TILED_MC", "1", 0);
#endif
    try {
        return ggml_backend_load(p.c_str()) != nullptr ? JNI_TRUE : JNI_FALSE;
    } catch (const std::exception & e) {
        LOGE("loadBackend: %s", e.what());
        return JNI_FALSE;
    }
}

// CPU 가 아닌 장치의 이름을 한 줄에 하나씩.
JNIEXPORT jbyteArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_devices(JNIEnv * env, jclass) {
    std::string out;
    for (size_t i = 0; i < ggml_backend_dev_count(); i++) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_CPU) continue;
        out += ggml_backend_dev_name(dev);
        out += "\n";
    }
    return to_bytes(env, out);
}

// 모델만 올린다. 컨텍스트는 올린 뒤에 남은 메모리를 보고 createContext() 로 만든다.
JNIEXPORT jlong JNICALL Java_com_magicconch_survival_llm_LlamaNative_loadModel(
        JNIEnv * env, jclass, jbyteArray path, jbyteArray device) {
    const std::string model_path = bytes(env, path);
    const std::string dev_name   = bytes(env, device);
    auto * s = new Session();
    try {
        llama_model_params mp = llama_model_default_params();
        // 장치를 직접 고른다. 비워 두면 llama.cpp 가 올라와 있는 가속 장치를 모두 쓰려 한다.
        ggml_backend_dev_t devs[2] = { nullptr, nullptr };
        if (!dev_name.empty()) {
            devs[0] = ggml_backend_dev_by_name(dev_name.c_str());
            if (devs[0] == nullptr) throw std::runtime_error("no such device: " + dev_name);
        }
        mp.devices      = devs;
        mp.n_gpu_layers = dev_name.empty() ? 0 : 999;
        // 가속 장치는 파일을 매핑해 쓰지 못한다고 알려서, 그대로 두면 llama.cpp 가 CPU 몫의 가중치까지 전부 메모리로 읽어 들인다.
        // Gemma 4 E 계열의 층별 임베딩 표는 수 GB 인데 토큰마다 몇 줄만 읽는다. 그 표는 파일에 둔 채 필요한 줄만 읽게 한다.
        if (!dev_name.empty()) mp.lazy_mode = LLAMA_LAZY_MODE_ON;
        s->model = llama_model_load_from_file(model_path.c_str(), mp);
        if (s->model == nullptr) throw std::runtime_error("model load failed");
        // 결정 모델에는 대화 템플릿이 없다. 물음을 읽는 틀은 Kotlin 의 DecisionModels 가 만든다.
        if (decision_meta(s->model, "type").empty()) s->tmpls = common_chat_templates_init(s->model, "");
        s->device = dev_name;
        return reinterpret_cast<jlong>(s);
    } catch (const std::exception & e) {
        LOGE("loadModel: %s", e.what());
        free_session(s);
        return 0;
    }
}

// 초안 모델을 올린다. loadModel() 뒤, createContext() 앞에 부른다. 본 모델과 짝이 맞지 않으면 false 이고 초안 없이 돈다.
// n_draft 는 한 번에 찍는 토큰 수의 상한, p_min 은 초안 모델이 이 확률보다 자신 없으면 거기서 찍기를 멈추는 값이다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_loadDraft(
        JNIEnv * env, jclass, jlong h, jbyteArray path, jint n_draft, jfloat p_min) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->model == nullptr || s->ctx != nullptr || s->draft_model != nullptr || n_draft <= 0) return JNI_FALSE;
    const std::string draft_path = bytes(env, path);
    llama_model * m = nullptr;
    try {
        // 받아들이지 않은 초안을 KV 캐시에서 지울 수 있어야 한다.
        if (llama_model_is_recurrent(s->model) || llama_model_is_hybrid(s->model)) throw std::runtime_error("the target cannot drop the tail of its memory");
        llama_model_params mp = llama_model_default_params();
        ggml_backend_dev_t devs[2] = { nullptr, nullptr };
        if (!s->device.empty()) devs[0] = ggml_backend_dev_by_name(s->device.c_str());
        mp.devices      = devs;
        mp.n_gpu_layers = s->device.empty() ? 0 : 999;
        m = llama_model_load_from_file(draft_path.c_str(), mp);
        if (m == nullptr) throw std::runtime_error("draft model load failed");
        // 짝이 안 맞는 파일을 그대로 붙이면 llama.cpp 가 프로세스를 죽인다(assert). 여기서 걸러 낸다.
        if (llama_model_n_layer_nextn(m) <= 0) throw std::runtime_error("not a multi-token prediction model");
        // 본 모델의 KV 캐시를 같이 쓰는 Gemma 식 초안만 받는다. 제 KV 를 따로 갖는 초안은 입력 전체를 초안 컨텍스트로도 계산해야 해서
        // 작은 묶음(DRAFT_BATCH)으로는 못 돌린다.
        char arch[64] = {0};
        if (llama_model_meta_val_str(m, "general.architecture", arch, sizeof(arch)) < 0 || std::strcmp(arch, "gemma4-assistant") != 0)
            throw std::runtime_error("only the Gemma 4 assistant draft is supported");
        if (llama_model_n_embd_out(m) != llama_model_n_embd_out(s->model)) throw std::runtime_error("the draft model was made for another target");
        if (!common_speculative_are_compatible(s->model, m)) throw std::runtime_error("the draft model uses another vocabulary");
        s->draft_model = m;
        s->n_draft     = n_draft;
        s->draft_p_min = p_min;
        return JNI_TRUE;
    } catch (const std::exception & e) {
        LOGE("loadDraft: %s", e.what());
        if (m != nullptr) llama_model_free(m);
        return JNI_FALSE;
    }
}

// 초안이 붙어 있는지. 컨텍스트를 만든 뒤에 안다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_hasDraft(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s != nullptr && s->spec != nullptr ? JNI_TRUE : JNI_FALSE;
}

// 이번 턴에 초안으로 찍은 토큰 수와, 그중 본 모델이 받아들인 수.
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_draftedTokens(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(s->drafted);
}

JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_acceptedTokens(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(s->accepted);
}

// 기억의 뒷부분만 지울 수 있는지. 순환 상태를 가진 모델(LFM 계열)은 못 지워서, 앞 턴의 입력에 그대로 이어 붙는 경우에만 다시 쓴다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_canDropTail(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr) return JNI_FALSE;
    return !llama_model_is_recurrent(s->model) && !llama_model_is_hybrid(s->model) ? JNI_TRUE : JNI_FALSE;
}

// 모델이 학습된 컨텍스트 길이. 이보다 길게 잡아도 뒤쪽은 제대로 읽지 못한다.
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_trainContext(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(llama_model_n_ctx_train(s->model));
}

// 토큰 하나가 KV 캐시에서 차지하는 바이트 수. 작은 컨텍스트를 잠깐 만들어 llama.cpp 가 실제로 잡는 크기를 잰다.
// 층 수와 폭으로 셈하면 어텐션 층이 일부뿐인 모델(LFM 계열)에서 몇 배로 크게 나와, 들어갈 컨텍스트를 못 쓴다.
// 재지 못하면 그 셈(모든 층이 컨텍스트 전체를 기억한다고 보는, 크게 나오는 쪽)으로 돌아간다.
JNIEXPORT jlong JNICALL Java_com_magicconch_survival_llm_LlamaNative_kvBytesPerToken(JNIEnv *, jclass, jlong h, jint kv) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr) return 0;
    if (s->ctx == nullptr) {
        try {
            g_kv_bytes = 0;
            llama_context * probe = llama_init_from_model(s->model, context_params(s, 512, 512, 1, kv));
            if (probe != nullptr) {
                const int64_t cells = llama_n_ctx(probe);
                const int64_t bytes = g_kv_bytes.load();
                llama_free(probe);
                if (bytes > 0 && cells > 0) return static_cast<jlong>((bytes + cells - 1) / cells);
            }
        } catch (const std::exception & e) {
            LOGE("kvBytesPerToken: %s", e.what());
        }
    }
    const int64_t n_layer = llama_model_n_layer(s->model);
    const int64_t n_embd  = llama_model_n_embd(s->model);
    const int64_t n_head  = llama_model_n_head(s->model);
    const int64_t n_kv    = llama_model_n_head_kv(s->model);
    const int64_t width   = n_head > 0 && n_kv > 0 ? n_embd / n_head * n_kv : n_embd;
    return static_cast<jlong>(2 * n_layer * static_cast<int64_t>(ggml_row_size(kv_type(kv), width)));
}

// 컨텍스트를 만든다. 이미 있으면 버리고 새로 만든다. 실패해도 모델은 남아 있어 더 작은 크기로 다시 부를 수 있다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_createContext(
        JNIEnv *, jclass, jlong h, jint n_ctx, jint n_threads, jint kv, jboolean decisions) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr) return JNI_FALSE;
    try {
        // 결정 모델로는 대화를 하지 못한다.
        if (s->tmpls == nullptr) throw std::runtime_error("not a chat model");
        s->decisions     = decisions == JNI_TRUE;
        s->decision_only = false;
        s->batch = common_batch();
        free_draft_context(s);
        if (s->ctx != nullptr) llama_free(s->ctx);
        s->ctx = nullptr;
        s->kv.clear();

        s->n_batch = std::min(512, static_cast<int>(n_ctx));
        s->ctx = llama_init_from_model(s->model, context_params(s, n_ctx, s->n_batch, n_threads, kv));
        if (s->ctx == nullptr) throw std::runtime_error("context init failed");

        s->batch = common_batch(s->ctx);
        attach_draft(s, n_threads, kv);
        LOGI("context n_ctx=%d threads=%d device=%s kv=%s", (int) llama_n_ctx(s->ctx), (int) n_threads, s->device.empty() ? "cpu" : s->device.c_str(), ggml_type_name(kv_type(kv)));
        return JNI_TRUE;
    } catch (const std::exception & e) {
        LOGE("createContext: %s", e.what());
        return JNI_FALSE;
    }
}

JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_contextSize(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr || s->ctx == nullptr ? 0 : static_cast<jint>(llama_n_ctx(s->ctx));
}

// 대화를 템플릿에 넣어 토큰으로 바꾸고, KV 캐시와 겹치지 않는 뒷부분만 계산한다. 입력 토큰 수 또는 음수 오류를 돌려준다.
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_prepare(
        JNIEnv * env, jclass, jlong h, jobjectArray roles, jobjectArray contents,
        jboolean thinking, jfloat temperature, jint top_k, jfloat top_p, jint max_out) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->ctx == nullptr || s->decision_only) return ERR_DECODE;
    // 멈춤 표시는 여기서 지우지 않는다. 이 함수에 들어오기 직전에 온 멈춤 신호를 잃으면 긴 입력을 끝까지 처리한다. 턴을 시작할 때 beginTurn() 이 지운다.
    s->done = true;
    s->raw.clear();
    s->content.clear();
    s->generated = 0;
    s->reused    = 0;
    s->max_out   = max_out;
    s->have_last = false;
    s->ready.clear();
    s->draft.clear();
    s->drafted  = 0;
    s->accepted = 0;

    const llama_vocab * vocab = llama_model_get_vocab(s->model);
    std::vector<llama_token> tokens;
    common_params_sampling   sp;
    sp.temp  = temperature;
    sp.top_k = top_k;
    sp.top_p = top_p;
    sp.min_p = 0.0f; // LiteRT-LM 쪽 샘플러(top-k, top-p, 온도)와 같은 조건으로 맞춘다
    try {
        common_chat_templates_inputs in;
        const jsize n = env->GetArrayLength(roles);
        for (jsize i = 0; i < n; i++) {
            auto r = static_cast<jbyteArray>(env->GetObjectArrayElement(roles, i));
            auto c = static_cast<jbyteArray>(env->GetObjectArrayElement(contents, i));
            common_chat_msg m;
            m.role    = bytes(env, r);
            m.content = bytes(env, c);
            in.messages.push_back(std::move(m));
            env->DeleteLocalRef(r);
            env->DeleteLocalRef(c);
        }
        in.use_jinja             = true;
        in.add_generation_prompt = true;
        in.enable_thinking       = thinking == JNI_TRUE;
        in.reasoning_format      = COMMON_REASONING_FORMAT_AUTO;
        s->chat = std::make_unique<common_chat_session>(s->tmpls.get(), vocab, in);
        s->chat->apply_sampling(sp);
        s->preserved = sp.preserved_tokens;
        s->stops     = s->chat->additional_stops();

        // 템플릿이 쓴 부분만 특수 토큰으로 읽는다. 사용자가 쓴 글 속의 "<start_of_turn>" 같은 글자는 그냥 글자다.
        bool first = true;
        for (const auto & part : s->chat->prompt().parts) {
            if (part.text.empty()) continue;
            const auto t = common_tokenize(vocab, part.text, first, !part.is_input);
            tokens.insert(tokens.end(), t.begin(), t.end());
            first = false;
        }
    } catch (const std::exception & e) {
        LOGE("prepare: %s", e.what());
        s->chat.reset();
        return ERR_TEMPLATE;
    }
    if (tokens.empty()) return ERR_TEMPLATE;
    if (static_cast<int>(tokens.size()) + MIN_ROOM > static_cast<int>(llama_n_ctx(s->ctx))) return ERR_OVERFLOW;

    // 앞부분이 같은 만큼은 KV 캐시를 그대로 쓴다. 마지막 토큰 하나는 확률을 얻으려고 늘 다시 계산한다.
    size_t keep = 0;
    while (keep < s->kv.size() && keep < tokens.size() && s->kv[keep] == tokens[keep]) keep++;
    if (keep == tokens.size()) keep--;
    if (keep < s->kv.size()) {
        // 모델에 따라(순환 상태, 슬라이딩 윈도) 중간부터는 지우지 못한다. 그때는 처음부터 다시 계산한다.
        if (keep == 0 || !llama_memory_seq_rm(llama_get_memory(s->ctx), 0, static_cast<llama_pos>(keep), -1)) {
            if (keep > 0 && !s->warned_no_reuse) {
                s->warned_no_reuse = true;
                LOGE("this model cannot drop the tail of its memory; the whole prompt is processed every turn");
            }
            reset_memory(s);
            keep = 0;
        } else {
            s->kv.resize(keep);
        }
    }
    s->reused = static_cast<int>(keep);

    const int ret = decode_from(s, tokens, keep);
    if (ret != 0) {
        reset_memory(s);
        return ret;
    }
    s->kv = tokens;

    if (s->smpl != nullptr) common_sampler_free(s->smpl);
    s->smpl = nullptr;
    try {
        // 템플릿이 준 문법을 읽지 못하면 예외를 던진다. JNI 밖으로 나가면 앱이 죽는다.
        s->smpl = common_sampler_init(s->model, sp);
    } catch (const std::exception & e) {
        LOGE("sampler: %s", e.what());
    }
    if (s->smpl == nullptr) return ERR_TEMPLATE;
    if (s->spec != nullptr) common_speculative_begin(s->spec, 0, s->kv);
    s->done = false;
    return static_cast<jint>(tokens.size());
}

// 토큰 하나를 만들고 지금까지의 답 전체를 돌려준다. 끝났으면 null 이고, 마지막 글은 content() 로 받는다.
JNIEXPORT jbyteArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_next(JNIEnv * env, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->ctx == nullptr || s->done || s->chat == nullptr) return nullptr;

    auto finish = [&]() -> jbyteArray {
        s->done = true;
        try {
            s->content = s->chat->finish().content;
        } catch (const std::exception & e) {
            LOGE("finish: %s", e.what());
        }
        return nullptr;
    };

    if (s->abort.load() || s->generated >= s->max_out || static_cast<int>(s->kv.size()) + 1 >= static_cast<int>(llama_n_ctx(s->ctx))) return finish();

    llama_token tok;
    if (s->spec != nullptr) {
        // 초안이 붙어 있으면 한 번에 여러 토큰이 확인돼 나온다. 하나씩 꺼내 내보낸다.
        try {
            if (s->ready.empty() && !speculate(s)) return finish();
        } catch (const std::exception & e) {
            LOGE("speculate: %s", e.what());
            reset_memory(s);
            return finish();
        }
        tok = s->ready.front();
        s->ready.pop_front();
        if (llama_vocab_is_eog(llama_model_get_vocab(s->model), tok)) return finish();
    } else {
        try {
            tok = common_sampler_sample(s->smpl, s->ctx, -1);
            common_sampler_accept(s->smpl, tok, true);
        } catch (const std::exception & e) {
            LOGE("sample: %s", e.what());
            return finish();
        }
        if (llama_vocab_is_eog(llama_model_get_vocab(s->model), tok)) return finish();

        s->batch.clear();
        s->batch.add(tok, static_cast<llama_pos>(s->kv.size()), 0, true);
        if (llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch.get()) != 0) {
            // 멈춘 것이 아니라 추론이 깨진 것이면 KV 캐시를 믿을 수 없다.
            if (!s->abort.load()) reset_memory(s);
            return finish();
        }
        s->kv.push_back(tok);
    }
    s->generated++;

    std::string piece;
    try {
        piece = common_token_to_piece(s->ctx, tok, s->preserved.count(tok) > 0);
        s->raw += piece;
    } catch (const std::exception & e) {
        LOGE("piece: %s", e.what());
        return finish();
    }
    for (const auto & stop : s->stops) {
        if (!stop.empty() && s->raw.find(stop) != std::string::npos) return finish();
    }
    try {
        common_chat_input chunk;
        chunk.append(piece, tok);
        s->content = s->chat->feed(chunk).content;
    } catch (const std::exception & e) {
        // 해석기가 못 읽는 출력이면 만든 글을 그대로 보여 준다.
        s->content = s->raw;
    }
    return to_bytes(env, s->content.substr(0, s->content.size() - incomplete_tail(s->content)));
}

// 판단 프롬프트를 읽고, 답의 첫 토큰이 labels 각각일 확률을 돌려준다. 글은 만들지 않는다.
// 돌려주는 배열은 [label 0 의 확률, ..., label n-1 의 확률, 덩어리] 다. 앞의 n 개는 label 들끼리 견준 값이라 합이 1 이고,
// "덩어리"는 어휘 전체에서 label 들이 차지한 확률이다. 이것이 작으면 모델이 보기 밖의 말을 하려던 것이라 답을 믿기 어렵다.
// 판단은 따로 둔 시퀀스에서 하고 끝나면 지운다. 대화의 KV 캐시와 다음 prepare() 의 재사용은 그대로다.
// 생성 중이거나, 판단용으로 만든 컨텍스트가 아니거나, 남은 자리에 프롬프트가 안 들어가면 null.
JNIEXPORT jfloatArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_decide(
        JNIEnv * env, jclass, jlong h, jobjectArray roles, jobjectArray contents, jobjectArray labels) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->ctx == nullptr || !s->decisions || !s->done) return nullptr;
    const llama_vocab * vocab = llama_model_get_vocab(s->model);
    const jsize n_labels = env->GetArrayLength(labels);
    if (n_labels < 2 || env->GetArrayLength(roles) != env->GetArrayLength(contents)) return nullptr;

    std::vector<llama_token> tokens;
    // label 하나에 토큰이 여럿일 수 있다("A" 와 " A"). 모델이 어느 쪽으로 쓰든 같은 답이므로 확률을 더한다.
    std::vector<std::vector<llama_token>> label_tokens(static_cast<size_t>(n_labels));
    try {
        common_chat_templates_inputs in;
        const jsize n = env->GetArrayLength(roles);
        for (jsize i = 0; i < n; i++) {
            auto r = static_cast<jbyteArray>(env->GetObjectArrayElement(roles, i));
            auto c = static_cast<jbyteArray>(env->GetObjectArrayElement(contents, i));
            common_chat_msg m;
            m.role    = bytes(env, r);
            m.content = bytes(env, c);
            in.messages.push_back(std::move(m));
            env->DeleteLocalRef(r);
            env->DeleteLocalRef(c);
        }
        in.use_jinja             = true;
        in.add_generation_prompt = true;
        in.enable_thinking       = false; // 생각을 켜면 첫 토큰이 답이 아니다
        in.reasoning_format      = COMMON_REASONING_FORMAT_AUTO;
        common_chat_session chat(s->tmpls.get(), vocab, in);
        bool first = true;
        for (const auto & part : chat.prompt().parts) {
            if (part.text.empty()) continue;
            const auto t = common_tokenize(vocab, part.text, first, !part.is_input);
            tokens.insert(tokens.end(), t.begin(), t.end());
            first = false;
        }
        for (jsize i = 0; i < n_labels; i++) {
            auto l = static_cast<jbyteArray>(env->GetObjectArrayElement(labels, i));
            const std::string text = bytes(env, l);
            env->DeleteLocalRef(l);
            auto & mine = label_tokens[static_cast<size_t>(i)];
            if (text.empty()) return nullptr; // 빈 글에 공백을 붙이면 공백 토큰 하나가 된다
            for (const std::string & form : { text, " " + text }) {
                const auto t = common_tokenize(vocab, form, false, false);
                if (t.size() == 1 && std::find(mine.begin(), mine.end(), t[0]) == mine.end()) mine.push_back(t[0]);
            }
            if (mine.empty()) {
                LOGE("decide: label \"%s\" is not a single token", text.c_str());
                return nullptr;
            }
        }
    } catch (const std::exception & e) {
        LOGE("decide: %s", e.what());
        return nullptr;
    }
    if (tokens.empty()) return nullptr;
    // 대화가 쓰고 있는 자리를 뺀 나머지에 들어가야 한다.
    if (s->kv.size() + tokens.size() > static_cast<size_t>(llama_n_ctx(s->ctx))) {
        LOGE("decide: no room (%d in use, %d needed)", (int) s->kv.size(), (int) tokens.size());
        return nullptr;
    }

    bool ok  = true;
    int  ret = 0;
    for (size_t i = 0; ok && i < tokens.size(); i += static_cast<size_t>(s->n_batch)) {
        if (s->abort.load()) {
            ok = false;
            break;
        }
        const size_t end = std::min(tokens.size(), i + static_cast<size_t>(s->n_batch));
        s->batch.clear();
        for (size_t j = i; j < end; j++) s->batch.add(tokens[j], static_cast<llama_pos>(j), DECIDE_SEQ, j + 1 == tokens.size());
        ret = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch.get());
        ok  = ret == 0;
    }

    std::vector<float> out;
    const float * logits = ok ? llama_get_logits_ith(s->ctx, -1) : nullptr;
    if (logits != nullptr) {
        const int n_vocab = llama_vocab_n_tokens(vocab);
        float top = logits[0];
        for (int i = 1; i < n_vocab; i++) top = std::max(top, logits[i]);
        double all = 0.0;
        for (int i = 0; i < n_vocab; i++) all += std::exp(static_cast<double>(logits[i] - top));
        double mass = 0.0;
        std::vector<double> p(static_cast<size_t>(n_labels), 0.0);
        for (size_t i = 0; i < p.size(); i++) {
            for (const llama_token t : label_tokens[i]) p[i] += std::exp(static_cast<double>(logits[t] - top));
            mass += p[i];
        }
        if (mass > 0.0) {
            for (const double v : p) out.push_back(static_cast<float>(v / mass));
            out.push_back(static_cast<float>(mass / all));
        }
    }
    // 판단에 쓴 자리를 돌려준다. 자리가 없었거나(1) 배치가 거절된(-1) 실패는 대화 시퀀스를 건드리지 않으므로 대화의 캐시는 둔다.
    // 못 지웠거나 계산 도중에 깨졌으면(-2 이하) 대화의 캐시까지 믿을 수 없으니 전부 비운다.
    const bool cleared = llama_memory_seq_rm(llama_get_memory(s->ctx), DECIDE_SEQ, -1, -1);
    if (!cleared || (ret < -1 && !s->abort.load())) reset_memory(s);
    if (out.empty()) return nullptr;

    jfloatArray a = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (a != nullptr) env->SetFloatArrayRegion(a, 0, static_cast<jsize>(out.size()), out.data());
    return a;
}

// 결정 모델의 종류(모델 파일의 "<arch>.decision.type"). 결정 모델이 아니면 빈 글.
JNIEXPORT jbyteArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_decisionType(JNIEnv * env, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->model == nullptr) return to_bytes(env, "");
    return to_bytes(env, decision_meta(s->model, "type"));
}

// 결정 모델의 보정 온도. 물음의 갈래(noul, choice, score)와 보기 수에 맞는 값을 모델 파일에서 찾는다. 없으면 0.
// 보기 수로 나눈 칸은 llama.cpp(tools/server/server-decision.cpp 의 get_temperature)와 같다.
JNIEXPORT jfloat JNICALL Java_com_magicconch_survival_llm_LlamaNative_decisionTemperature(
        JNIEnv * env, jclass, jlong h, jbyteArray type, jint n_options) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->model == nullptr) return 0.0f;
    const std::string name   = bytes(env, type);
    const char *      bucket = n_options <= 2 ? "2" : n_options <= 5 ? "3_5" : n_options <= 10 ? "6_10" : "11";
    for (const std::string & key : { "temperature." + name + "." + bucket, "temperature." + name }) {
        const std::string val = decision_meta(s->model, key);
        if (val.empty()) continue;
        const float t = std::strtof(val.c_str(), nullptr);
        if (t > 0.0f) return t;
    }
    return 0.0f;
}

// 결정 모델을 읽을 컨텍스트를 만든다. 이미 있으면 버리고 새로 만든다.
// 결정 모델은 앞뒤를 다 보는(non-causal) 모델이라 물음 전체를 한 번에 계산해야 한다. 그래서 한 번에 계산하는 토큰 수(n_ubatch)를
// 컨텍스트 크기와 같게 잡는다. 가속 장치의 계산 버퍼가 이 수에 비례하므로 n_ctx 는 물음이 들어갈 만큼만 준다.
JNIEXPORT jboolean JNICALL Java_com_magicconch_survival_llm_LlamaNative_createDecisionContext(
        JNIEnv *, jclass, jlong h, jint n_ctx, jint n_threads) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->model == nullptr || n_ctx <= 0) return JNI_FALSE;
    try {
        if (decision_meta(s->model, "type").empty()) throw std::runtime_error("not a decision model");
        s->decisions     = false;
        s->decision_only = false;
        s->batch = common_batch();
        free_draft_context(s);
        if (s->ctx != nullptr) llama_free(s->ctx);
        s->ctx = nullptr;
        s->kv.clear();

        s->n_batch = static_cast<int>(n_ctx);
        llama_context_params cp = context_params(s, n_ctx, s->n_batch, n_threads, 0);
        cp.n_ubatch      = cp.n_batch;
        cp.n_outputs_max = 1;
        s->ctx = llama_init_from_model(s->model, cp);
        if (s->ctx == nullptr) throw std::runtime_error("context init failed");

        s->batch         = common_batch(s->ctx);
        s->decision_only = true;
        LOGI("decision context n_ctx=%d threads=%d device=%s causal=%d", (int) llama_n_ctx(s->ctx), (int) n_threads,
             s->device.empty() ? "cpu" : s->device.c_str(), llama_get_causal_attn(s->ctx) ? 1 : 0);
        return JNI_TRUE;
    } catch (const std::exception & e) {
        LOGE("createDecisionContext: %s", e.what());
        return JNI_FALSE;
    }
}

// 결정 모델로 물음 하나를 읽는다. prompt 는 틀에 넣은 물음 전체다(앞에 BOS 를 더하지 않고, 제어 토큰은 제어 토큰으로 읽는다).
// labels 는 답으로 읽을 토큰의 글을 보기 차례로 늘어놓은 것이고, groups 는 보기마다 그 글이 몇 개인지다.
// 돌려주는 값은 보기마다의 로짓이다: 그 보기의 글 가운데 토큰 하나로 떨어지는 것들의 로짓 중 가장 큰 값.
// 확률로 바꾸는 일(온도, softmax)은 부르는 쪽이 한다. 물음이 컨텍스트에 안 들어가거나 보기의 글이 토큰 하나가 못 되면 null.
JNIEXPORT jfloatArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_readDecision(
        JNIEnv * env, jclass, jlong h, jbyteArray prompt, jobjectArray labels, jintArray groups) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr || s->ctx == nullptr || !s->decision_only) return nullptr;
    const llama_vocab * vocab = llama_model_get_vocab(s->model);
    const jsize n_groups = env->GetArrayLength(groups);
    const jsize n_labels = env->GetArrayLength(labels);
    if (n_groups < 2) return nullptr;
    std::vector<jint> sizes(static_cast<size_t>(n_groups));
    env->GetIntArrayRegion(groups, 0, n_groups, sizes.data());

    std::vector<llama_token>              tokens;
    std::vector<std::vector<llama_token>> label_tokens(static_cast<size_t>(n_groups));
    try {
        tokens = common_tokenize(vocab, bytes(env, prompt), false, true);
        jsize at = 0;
        for (jsize g = 0; g < n_groups; g++) {
            const jint size = sizes[static_cast<size_t>(g)];
            if (size <= 0 || at + size > n_labels) return nullptr;
            auto & mine = label_tokens[static_cast<size_t>(g)];
            for (jint k = 0; k < size; k++) {
                auto l = static_cast<jbyteArray>(env->GetObjectArrayElement(labels, at + k));
                const std::string form = bytes(env, l);
                env->DeleteLocalRef(l);
                if (form.empty()) continue;
                const auto t = common_tokenize(vocab, form, false, false);
                if (t.size() == 1 && std::find(mine.begin(), mine.end(), t[0]) == mine.end()) mine.push_back(t[0]);
            }
            at += size;
            if (mine.empty()) {
                LOGE("readDecision: option %d has no single-token label", (int) g);
                return nullptr;
            }
        }
    } catch (const std::exception & e) {
        LOGE("readDecision: %s", e.what());
        return nullptr;
    }
    // 한 번에 계산하지 못하는 길이면 llama.cpp 가 프로세스를 멈춘다(GGML_ASSERT). 여기서 걸러야 한다.
    if (tokens.empty() || tokens.size() > static_cast<size_t>(s->n_batch) || tokens.size() > static_cast<size_t>(llama_n_ctx(s->ctx))) {
        LOGE("readDecision: prompt of %d tokens does not fit in %d", (int) tokens.size(), s->n_batch);
        return nullptr;
    }
    if (s->abort.load()) return nullptr;

    // 물음마다 처음부터 읽는다. 앞 물음의 흔적이 남아 있으면 지운다.
    llama_memory_t memory = llama_get_memory(s->ctx);
    if (memory != nullptr) llama_memory_clear(memory, true);
    s->batch.clear();
    for (size_t j = 0; j < tokens.size(); j++) s->batch.add(tokens[j], static_cast<llama_pos>(j), 0, j + 1 == tokens.size());
    const int ret = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, s->batch.get());

    std::vector<float> out;
    const float * logits = ret == 0 ? llama_get_logits_ith(s->ctx, -1) : nullptr;
    if (logits != nullptr) {
        for (const auto & group : label_tokens) {
            float best = logits[group[0]];
            for (const llama_token t : group) best = std::max(best, logits[t]);
            out.push_back(best);
        }
    }
    if (memory != nullptr) llama_memory_clear(memory, true);
    if (out.empty()) {
        if (!s->abort.load()) LOGE("readDecision: decode failed (%d)", ret);
        return nullptr;
    }

    jfloatArray a = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (a != nullptr) env->SetFloatArrayRegion(a, 0, static_cast<jsize>(out.size()), out.data());
    return a;
}

JNIEXPORT jbyteArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_content(JNIEnv * env, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s == nullptr) return to_bytes(env, "");
    return to_bytes(env, s->content.substr(0, s->content.size() - incomplete_tail(s->content)));
}

// 턴을 시작할 때 부른다. 쉬는 동안 들어온 멈춤 신호(대화 지우기 등)가 다음 답을 막지 않게 지운다.
JNIEXPORT void JNICALL Java_com_magicconch_survival_llm_LlamaNative_beginTurn(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s != nullptr) s->abort.store(false);
}

JNIEXPORT void JNICALL Java_com_magicconch_survival_llm_LlamaNative_cancel(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    if (s != nullptr) s->abort.store(true);
}

// KV 캐시에 들어 있는 토큰 수(입력 + 만든 답).
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_tokenCount(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(s->kv.size());
}

// 이번 턴에 내보낸 토큰 수. 초안이 붙어 있으면 KV 캐시의 토큰 수와 조금 다르다(마지막 토큰은 아직 계산 전이다).
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_generatedTokens(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(s->generated);
}

// 직전 prepare() 에서 다시 계산하지 않고 넘어간 토큰 수.
JNIEXPORT jint JNICALL Java_com_magicconch_survival_llm_LlamaNative_reusedTokens(JNIEnv *, jclass, jlong h) {
    auto * s = reinterpret_cast<Session *>(h);
    return s == nullptr ? 0 : static_cast<jint>(s->reused);
}

JNIEXPORT void JNICALL Java_com_magicconch_survival_llm_LlamaNative_free(JNIEnv *, jclass, jlong h) {
    free_session(reinterpret_cast<Session *>(h));
}

JNIEXPORT jbyteArray JNICALL Java_com_magicconch_survival_llm_LlamaNative_systemInfo(JNIEnv * env, jclass) {
    return to_bytes(env, llama_print_system_info());
}

} // extern "C"
