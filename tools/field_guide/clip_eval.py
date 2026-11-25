"""도감 팩 사진으로 이미지 검색 정확도를 잰다.

python clip_eval.py <pack.fieldguide> <model> <pretrained|-> <tag> <outdir>
  예: hf-hub:imageomics/bioclip -   /  MobileCLIP-S2 datacompdr

평가
  A 이미지 최근접(LOO): 사진이 2장 이상인 종의 사진 한 장을 질의로, 나머지 모든 사진을 갤러리로. 종 점수 = 그 종 사진들과의 최대 유사도.
  B 학명 문장(zero-shot): "a photo of <학명>." 문장과의 유사도로 전체 종 순위.
  C A와 B 결합(질의마다 종 점수를 z-점수로 바꿔 더한다). 갤러리 사진이 없는 종은 B 만으로 경쟁한다.
"""
import io, json, os, sqlite3, sys, time
from collections import defaultdict
import numpy as np
import torch, open_clip
from PIL import Image

pack, model_name, pretrained, tag, outdir = sys.argv[1:6]
pretrained = None if pretrained == '-' else pretrained
os.makedirs(outdir, exist_ok=True)
torch.set_num_threads(os.cpu_count() or 4)

db = sqlite3.connect(pack)
species = [dict(key=k, cat=c, ko=ko, sci=s, danger=d) for k, c, ko, s, d in
           db.execute("select key, cat, ko, sci, danger from species where cat != 'knot' order by cat, sort")]
sp_index = {s['key']: i for i, s in enumerate(species)}
photos = [(k, i, bytes(b), u) for k, i, b, u in db.execute("select species_key, idx, data, url from photos order by species_key, idx") if k in sp_index]
print(f'{len(species)} species, {len(photos)} photos', flush=True)

model, _, preprocess = open_clip.create_model_and_transforms(model_name, pretrained=pretrained)
tokenizer = open_clip.get_tokenizer(model_name)
model.eval()

cache = os.path.join(outdir, f'emb-{tag}.npz')
if os.path.exists(cache):
    z = np.load(cache); img, txt = z['img'], z['txt']
else:
    t0 = time.time()
    feats = []
    with torch.no_grad():
        for s in range(0, len(photos), 32):
            batch = torch.stack([preprocess(Image.open(io.BytesIO(p[2])).convert('RGB')) for p in photos[s:s + 32]])
            f = model.encode_image(batch); feats.append(torch.nn.functional.normalize(f, dim=-1).numpy())
            print(f'  img {s + len(batch)}/{len(photos)}', flush=True)
        img = np.concatenate(feats)
        tf = []
        for s in range(0, len(species), 64):
            toks = tokenizer([f"a photo of {sp['sci']}." for sp in species[s:s + 64]])
            f = model.encode_text(toks); tf.append(torch.nn.functional.normalize(f, dim=-1).numpy())
        txt = np.concatenate(tf)
    dt = time.time() - t0
    print(f'embedded in {dt:.0f}s ({dt / len(photos) * 1000:.0f} ms/photo incl. text)', flush=True)
    np.savez(cache, img=img, txt=txt)

owner = np.array([sp_index[p[0]] for p in photos])
by_sp = defaultdict(list)
for j, p in enumerate(photos): by_sp[owner[j]].append(j)
obs = [p[3] for p in photos]

def zs(v):
    m = np.isfinite(v); out = np.full_like(v, -np.inf)
    out[m] = (v[m] - v[m].mean()) / (v[m].std() + 1e-9); return out

N = len(species)
MIXW = float(os.environ.get('MIXW', '0.5'))
import re
def source(u):
    u = u or ''
    if 'wikimedia' in u or 'commons' in u: return 'commons'
    m = re.search(r'inaturalist\.org/observations/(\d+)', u)
    # iNat21(BioCLIP 학습 자료의 큰 몫)은 2020년까지의 관찰. 관찰 번호 1억 이후는 2021년 이후다.
    return 'inat_new' if m and int(m.group(1)) > 100_000_000 else 'inat_old'
rows = []
for q in range(len(photos)):
    t = owner[q]
    sims = img @ img[q]; sims[q] = -np.inf
    img_sc = np.full(N, -np.inf)
    for s_i, js in by_sp.items():
        v = max(sims[j] for j in js)
        if np.isfinite(v): img_sc[s_i] = v
    txt_sc = txt @ img[q]
    zi = zs(img_sc); zi[~np.isfinite(zi)] = 0.0  # 사진 없는 종은 이미지 가산 없이 학명 점수로만 경쟁
    comb = zs(txt_sc) + MIXW * zi
    def rank(sc): return int((sc > sc[t]).sum()) + 1 if np.isfinite(sc[t]) else 10**6
    others = [j for j in by_sp[t] if j != q]
    rows.append(dict(
        cat=species[t]['cat'], danger=species[t]['danger'], has_gallery=bool(others),
        src=source(obs[q]),
        same_obs=bool(others) and all(obs[j] == obs[q] for j in others),
        rA=rank(img_sc), rB=rank(txt_sc), rC=rank(comb),
        top1A=int(np.argmax(img_sc)), top1C=int(np.argmax(comb)),
    ))

def pct(xs): return f'{100 * np.mean(xs):5.1f}%' if xs else '   - '
report = {'tag': tag, 'model': model_name, 'species': N, 'photos': len(photos)}
lines = [f'== {tag} ({model_name}) — {N} species, {len(photos)} photos']
cats = ['mushroom', 'plant_toxic', 'plant_edible', 'snake', 'hazard']
lines.append(f"{'':14}{'n':>5} | {'img@1':>6} {'img@5':>6} | {'txt@1':>6} {'txt@5':>6} | {'mix@1':>6} {'mix@5':>6}")
for c in cats + ['ALL']:
    g = [r for r in rows if r['has_gallery'] and (c == 'ALL' or r['cat'] == c)]
    lines.append(f"{c:14}{len(g):5} | {pct([r['rA'] <= 1 for r in g])} {pct([r['rA'] <= 5 for r in g])} | "
                 f"{pct([r['rB'] <= 1 for r in g])} {pct([r['rB'] <= 5 for r in g])} | {pct([r['rC'] <= 1 for r in g])} {pct([r['rC'] <= 5 for r in g])}")
g1 = [r for r in rows if not r['has_gallery']]
lines.append(f"사진 1장뿐인 종(갤러리에 같은 종 없음) {len(g1)}장: txt@5 {pct([r['rB'] <= 5 for r in g1])}, mix@5 {pct([r['rC'] <= 5 for r in g1])}")
same = [r for r in rows if r['same_obs']]
diff = [r for r in rows if r['has_gallery'] and not r['same_obs']]
lines.append(f"두 장이 같은 관찰 기록에서 온 질의 {len(same)}장 img@1 {pct([r['rA'] <= 1 for r in same])} / 다른 관찰 {len(diff)}장 img@1 {pct([r['rA'] <= 1 for r in diff])}")
# 안전: 치명적·독성 종 사진인데 1순위가 식용으로 나오는 비율
bad = [r for r in rows if r['has_gallery'] and r['danger'] in ('deadly', 'toxic')]
lines.append(f"치명·독성 사진 {len(bad)}장 중 1순위가 '식용' 종: img {pct([species[r['top1A']]['danger'] == 'edible' for r in bad])}, mix {pct([species[r['top1C']]['danger'] == 'edible' for r in bad])}")
lines.append(f"[결합 가중치 MIXW={MIXW}] 출처별 (inat_old 는 학습 자료에 들었을 수 있음)")
for src in ['inat_old', 'inat_new', 'commons']:
    g = [r for r in rows if r['has_gallery'] and r['src'] == src]
    lines.append(f"  {src:9}{len(g):5} | img@1 {pct([r['rA'] <= 1 for r in g])} img@5 {pct([r['rA'] <= 5 for r in g])} | "
                 f"txt@1 {pct([r['rB'] <= 1 for r in g])} txt@5 {pct([r['rB'] <= 5 for r in g])} | mix@1 {pct([r['rC'] <= 1 for r in g])} mix@5 {pct([r['rC'] <= 5 for r in g])}")
txt_out = '\n'.join(lines)
print(txt_out)
open(os.path.join(outdir, f'report-{tag}.txt'), 'w', encoding='utf-8').write(txt_out + '\n')
