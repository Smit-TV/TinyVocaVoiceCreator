"""A cloned voice reads its list until there is enough speech or the time is up, then a recognizer checks it. usage: gen.py PART 0 GEN_END CHECK_END"""
import sys, json, time, glob, os, tarfile
from pathlib import Path
import numpy as np, soundfile as sf, torch, librosa
VS, OPT, GEN_END, CHECK_END = sys.argv[1].split(','), sys.argv[2] == '1', float(sys.argv[3]), float(sys.argv[4])
FIRST, LANG, TARGET = json.load(open('/kaggle/tmp/sample.json'))['text'], os.environ['LANG2'], float(os.environ['TARGET'])
W = Path('/kaggle/tmp/work'); C = Path('/kaggle/tmp/clips'); C.mkdir(parents=True, exist_ok=True)
read = lambda f: [json.loads(l) for l in open(f) if l.endswith('\n')] if os.path.exists(f) else []
todo = {v: json.load(open(W / f'{v}.json')) for v in VS}
DT = os.environ.get('DT', 'bfloat16'); BS = int(os.environ.get('BS', '16')); LIMIT = int(os.environ.get('LIMIT', '100000')); WIN = int(os.environ.get('WIN', '2400'))
CPU = not torch.cuda.is_available()
@torch.inference_mode()
def speak(m, cache, texts):
    """The model's own _inference, for several texts with the same number of tokens at once."""
    full = [m.text_tokenizer(cache['prompt_text'] + t) + [m.audio_start_token] for t in texts]; n = len(full[0]); assert all(len(x) == n for x in full)
    B, P, D, dev, dt = len(texts), m.patch_size, m.audio_vae.latent_dim, m.device, m._dtype()
    rt, rf, rm, ra = m._make_ref_prefix(cache['ref_audio_feat'], torch.device('cpu')); pf = cache['audio_feat']; k = pf.size(0)
    tok = torch.stack([torch.cat([rt, torch.tensor(x, dtype=torch.int32), torch.zeros(k, dtype=torch.int32)]) for x in full]).long().to(dev)
    feat = torch.cat([rf, torch.zeros(n, P, D), pf])[None].repeat(B, 1, 1, 1).to(dev).to(dt)
    tm = torch.cat([rm, torch.ones(n, dtype=torch.int32), torch.zeros(k, dtype=torch.int32)])[None].repeat(B, 1).to(dev); am = torch.cat([ra, torch.zeros(n, dtype=torch.int32), torch.ones(k, dtype=torch.int32)])[None].repeat(B, 1).to(dev)
    own = [len(m.text_tokenizer(t)) for t in texts]; top = [min(int(o * 6 + 10), 1000 - tok.shape[1]) for o in own]
    if getattr(m, 'rows', 0) != B:
        for lm in (m.base_lm, m.residual_lm): lm.setup_cache(B, 1024, dev, dt)
        m.rows = B
    fe = m.enc_to_lm_proj(m.feat_encoder(feat)); scale = m.config.lm_config.scale_emb if m.config.lm_config.use_mup else 1.0
    h, kv = m.base_lm(inputs_embeds=tm.unsqueeze(-1) * (m.base_lm.embed_tokens(tok) * scale) + am.unsqueeze(-1) * fe, is_causal=True); m.base_lm.kv_cache.fill_caches(kv)
    h = m.fsq_layer(h) * am.unsqueeze(-1) + h * tm.unsqueeze(-1); lm = h[:, -1, :]
    r, kv = m.residual_lm(inputs_embeds=m.fusion_concat_proj(torch.cat((h, am.unsqueeze(-1) * fe), -1)), is_causal=True); m.residual_lm.kv_cache.fill_caches(kv); res = r[:, -1, :]
    cond = feat[:, -1]; ctx = min(3, k); seq = list(feat[:, -ctx:].split(1, dim=1)); end = [None] * B
    for i in range(max(top)):
        p = m.feat_decoder(mu=torch.cat((m.lm_to_dit_proj(lm), m.res_to_dit_proj(res)), -1), patch_size=P, cond=cond.transpose(1, 2).contiguous(), n_timesteps=10, cfg_value=2.0).transpose(1, 2)
        cur = m.enc_to_lm_proj(m.feat_encoder(p.unsqueeze(1))); seq.append(p.unsqueeze(1)); cond = p
        stop = m.stop_head(m.stop_actn(m.stop_proj(lm))).argmax(-1).tolist()
        for j in range(B):
            if end[j] is None and i > 2 and stop[j] == 1: end[j] = i + 1
        if all(e is not None or i + 1 >= top[j] for j, e in enumerate(end)): break
        lm = m.fsq_layer(m.base_lm.forward_step(cur[:, 0, :], torch.tensor([m.base_lm.kv_cache.step()], device=dev)).clone())
        res = m.residual_lm.forward_step(m.fusion_concat_proj(torch.cat((lm, cur[:, 0, :]), -1)), torch.tensor([m.residual_lm.kv_cache.step()], device=dev)).clone()
    z = torch.cat(seq, 1).float(); out = []; one = P * m._decode_chunk_size
    for j in range(B):
        if end[j] is None: out.append(None); continue        # never stopped: a bad take
        w = m.audio_vae.decode(z[j:j + 1, :ctx + end[j]].reshape(1, -1, D).transpose(1, 2))[..., one * ctx:]; out.append(w.float().cpu().numpy().ravel())
    return out
if time.time() < GEN_END - 60:
    from voxcpm.model.voxcpm2 import VoxCPM2Model
    from huggingface_hub import snapshot_download
    src = Path(snapshot_download('openbmb/VoxCPM2', revision='7936080b41163874f38610f46f438e2c0757f9fd')); d = Path(f'/kaggle/tmp/model-{VS[0]}-{DT}'); d.mkdir(parents=True, exist_ok=True)
    for f in src.iterdir():
        if f.name != 'config.json' and not (d / f.name).exists(): (d / f.name).symlink_to(f.resolve())
    (d / 'config.json').write_text(json.dumps({**json.load(open(src / 'config.json')), 'dtype': DT, 'max_length': 1024}))
    m = VoxCPM2Model.from_local(str(d), optimize=False); rate = m.sample_rate; print('type', m._dtype(), next(m.base_lm.parameters()).dtype, 'rate', rate, flush=True)
    cache = {}
    for v in VS:
        f = '/kaggle/tmp/sample.wav'; cache[v] = m.build_prompt_cache(prompt_text=FIRST, prompt_wav_path=f, reference_wav_path=f)
    def plan(v):        # lines of equal length together, but every stretch of the list stays mixed
        import random
        skip = {r['i'] for f in [W / f'{v}.jsonl'] for r in read(f)}; L = todo[v][:LIMIT]; keep = {}
        for a in range(0, len(L), WIN):
            for i in range(a, min(a + WIN, len(L))):
                if i not in skip: keep.setdefault((len(m.text_tokenizer(FIRST + L[i])), len(m.text_tokenizer(L[i]))), []).append(i)
            if a == 0: print(v, 'lines done before:', len(skip), flush=True)
            out = []; last = a + WIN >= len(L)
            for k, q in list(keep.items()):
                while len(q) >= BS or q and (last or q[0] < a): out.append(q[:BS]); del q[:BS]      # what is left over waits for one more stretch
            random.Random(a).shuffle(out); yield from out
    T0 = time.time(); n = bad = 0; sec = sum(x.get('seconds', 0) for v in VS for x in read(W / f'{v}.jsonl')); G0 = sec; G = {v: plan(v) for v in VS}; shown = 0
    while G and time.time() < GEN_END and sec < TARGET:
        for v in list(G):
            ids = next(G[v], None)
            if ids is None: del G[v]; continue
            if time.time() >= GEN_END: break
            torch.manual_seed(ids[0]); torch.cuda.manual_seed_all(ids[0]); a = time.time(); out = speak(m, cache[v], [todo[v][i] for i in ids]); el = time.time() - a
            for i, w in zip(ids, out):
                r = dict(voice=v, i=i, text=todo[v][i])
                if w is None or not np.isfinite(w).all(): r['failed'] = 'no end' if w is None else 'not a number'; bad += 1
                else: sf.write(C / f'{v}-{i:05d}.flac', w, rate, subtype='PCM_16'); r.update(file=f'{v}-{i:05d}.flac', seconds=len(w) / rate, took=el / len(ids), rows=len(ids)); sec += len(w) / rate; n += 1
                with open(W / f'{v}.jsonl', 'a') as f: f.write(json.dumps(r, ensure_ascii=False) + '\n')
            if time.time() - shown > (20 if CPU else 120): shown = time.time(); print('%s: %d lines, %d bad, %.0f s of speech in %.0f s, last group %d in %.0f s, memory %.1f GB' % (','.join(VS), n, bad, sec, time.time() - T0, len(ids), el, 0 if CPU else torch.cuda.max_memory_reserved() / 1e9), flush=True)
    print('SPEED %s %s groups of %d: %.2f s of speech per second (%d lines, %d bad, %.0f s)' % (','.join(VS), DT, BS, (sec - G0) / (time.time() - T0), n, bad, sec), flush=True)
    del m; torch.cuda.empty_cache()
from transformers import WhisperProcessor, WhisperForConditionalGeneration
DEV = 'cuda' if torch.cuda.is_available() else 'cpu'
N = 'openai/whisper-large-v3-turbo'; p = WhisperProcessor.from_pretrained(N); a = WhisperForConditionalGeneration.from_pretrained(N, torch_dtype=torch.float32 if not torch.cuda.is_available() else torch.float16).to(DEV).eval(); T0 = time.time(); k = 0
for v in VS:
    have = {r['i'] for r in read(W / f'{v}.heard.jsonl')}; R = sorted((r for r in read(W / f'{v}.jsonl') if 'file' in r and r['i'] not in have and (C / r['file']).exists()), key=lambda r: r['i'])
    for b in range(0, len(R), 16):
        if time.time() > CHECK_END: break
        q = R[b:b + 16]; x = [librosa.load(C / r['file'], sr=16000)[0] for r in q]
        with torch.inference_mode(): h = p.batch_decode(a.generate(p(x, sampling_rate=16000, return_tensors='pt').input_features.to(DEV, a.dtype), language=LANG, task='transcribe', max_new_tokens=110), skip_special_tokens=True)
        with open(W / f'{v}.heard.jsonl', 'a') as f: f.writelines(json.dumps(dict(i=r['i'], heard=s.strip()), ensure_ascii=False) + '\n' for r, s in zip(q, h))
        k += len(q)
print('CHECKED %s: %d in %.0f s' % (','.join(VS), k, time.time() - T0), flush=True)
