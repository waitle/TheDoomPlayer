"""도감 사진 검색용 BioCLIP 2 이미지 인코더(ONNX int8)와 팩에 넣을 벡터를 만든다.

  python vision_export.py --pack <fieldguide 팩> --out <모델을 둘 폴더> --date 2026-11-19

만드는 것
  <out>/bioclip2-image-int8-<date>.onnx   앱이 내려받는 모델(이미지 → 768차원 단위 벡터)
  <out>/vision-manifest.json              서버 manifest(형식은 docs/FIELD_GUIDE.md)
  tools/field_guide/.cache/embed/vectors.bin, vectors.json
      팩에 넣을 벡터. 종마다 학명 문장 벡터(text) 하나와 사진마다 이미지 벡터(photo).
      packtool guide-build --vectors 가 읽는다.

앱과 같은 전처리를 쓴다: 짧은 변을 224로 줄이고(쌍선형) 가운데 224×224 를 자른 뒤 CLIP 평균·표준편차로 정규화.
사진 벡터는 앱이 쓰는 int8 모델로 만들어 질의와 같은 공간에 둔다. 학명 문장 벡터는 원래 모델(fp32)의 글자 인코더로 만든다.
필요한 것: torch, open_clip_torch, onnx, onnxruntime, numpy, pillow.
"""
import argparse, hashlib, io, json, os, sqlite3, struct

import numpy as np
import onnx
import onnxruntime as ort
import open_clip
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
MODEL = 'hf-hub:imageomics/bioclip-2'
SIZE = 224
MEAN = np.array([0.48145466, 0.4578275, 0.40821073], dtype=np.float32)
STD = np.array([0.26862954, 0.26130258, 0.27577711], dtype=np.float32)


def prep(data: bytes) -> np.ndarray:
    im = Image.open(io.BytesIO(data)).convert('RGB')
    w, h = im.size
    s = SIZE / min(w, h)
    im = im.resize((max(SIZE, round(w * s)), max(SIZE, round(h * s))), Image.BILINEAR)
    w, h = im.size
    l, t = (w - SIZE) // 2, (h - SIZE) // 2
    im = im.crop((l, t, l + SIZE, t + SIZE))
    a = (np.asarray(im, dtype=np.float32) / 255.0 - MEAN) / STD
    return a.transpose(2, 0, 1)


class Visual(torch.nn.Module):
    def __init__(self, m):
        super().__init__(); self.m = m

    def forward(self, pixels):
        return torch.nn.functional.normalize(self.m.encode_image(pixels), dim=-1)


def sha256(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 20), b''): h.update(b)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--pack', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--date', required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    embed_dir = os.path.join(HERE, '.cache', 'embed'); os.makedirs(embed_dir, exist_ok=True)
    model_id = f'bioclip-2-int8-{a.date}'

    model, _, _ = open_clip.create_model_and_transforms(MODEL)
    tok = open_clip.get_tokenizer(MODEL)
    model.eval()

    fp32 = os.path.join(embed_dir, 'image-fp32.onnx')
    if not os.path.exists(fp32):
        torch.onnx.export(Visual(model), torch.zeros(1, 3, SIZE, SIZE), fp32, input_names=['pixels'], output_names=['embedding'],
                          dynamic_axes={'pixels': {0: 'n'}, 'embedding': {0: 'n'}}, opset_version=17, dynamo=False)
    out = os.path.join(a.out, f'bioclip2-image-int8-{a.date}.onnx')
    # Conv 는 ConvInteger 가 되는데 ORT CPU 에 구현이 없어 MatMul(가중치 대부분)만 줄인다.
    quantize_dynamic(fp32, out, weight_type=QuantType.QInt8, per_channel=True, op_types_to_quantize=['MatMul'])
    m = onnx.load(out)
    for k, v in {'embed_model': model_id, 'embed_dim': '768', 'input_size': str(SIZE), 'source': 'imageomics/bioclip-2 (MIT)'}.items():
        e = m.metadata_props.add(); e.key, e.value = k, v
    onnx.save(m, out)
    print('model', out, os.path.getsize(out) // 1_000_000, 'MB')

    db = sqlite3.connect(a.pack)
    species = db.execute("SELECT key, sci FROM species WHERE cat != 'knot' ORDER BY cat, sort").fetchall()
    photos = db.execute("SELECT species_key, idx, data FROM photos ORDER BY species_key, idx").fetchall()

    keys, vecs = [], []
    with torch.no_grad():
        for s in range(0, len(species), 64):
            chunk = species[s:s + 64]
            t = torch.nn.functional.normalize(model.encode_text(tok([f'a photo of {sci}.' for _, sci in chunk])), dim=-1).numpy()
            for (k, _), v in zip(chunk, t): keys.append({'key': k, 'kind': 'text', 'idx': 0}); vecs.append(v)
    sess = ort.InferenceSession(out, providers=['CPUExecutionProvider'])
    for i, (k, idx, data) in enumerate(photos):
        v = sess.run(None, {'pixels': prep(bytes(data))[None]})[0][0]
        keys.append({'key': k, 'kind': 'photo', 'idx': idx}); vecs.append(v)
        if i % 100 == 0: print(f'  photo {i}/{len(photos)}', flush=True)
    arr = np.asarray(vecs, dtype='<f4')
    arr.tofile(os.path.join(embed_dir, 'vectors.bin'))
    json.dump({'model': model_id, 'dim': int(arr.shape[1]), 'rows': keys}, open(os.path.join(embed_dir, 'vectors.json'), 'w'), ensure_ascii=False)
    print('vectors', arr.shape)

    man = {'format': 1, 'version': a.date, 'file': os.path.basename(out), 'bytes': os.path.getsize(out), 'sha256': sha256(out),
           'count': 768, 'model': model_id}
    json.dump(man, open(os.path.join(a.out, 'vision-manifest.json'), 'w'), indent=2)
    print(json.dumps(man, indent=2))


if __name__ == '__main__':
    main()
