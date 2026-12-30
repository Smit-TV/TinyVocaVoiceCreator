# Tiny Voca Voice Creator: teaches a Tiny Voca model of any language the new voice, from the long recordings, and packs it for Tiny Voca Fast.
# The app writes above this line: STEPS and HOURS (the training stops then, even if steps are left), and FILES (anyvoice.py, pitch.py, tests.py and the file of the language).
import base64, glob, hashlib, json, os, shutil, socket, statistics, subprocess, sys, tarfile, threading, time, traceback, urllib.request, zipfile

START = time.time()
IN, OUT, TMP = (os.environ.get(name, usual) for name, usual in (('IN', '/kaggle/input/'), ('OUT', '/kaggle/working/'), ('TMP', '/kaggle/tmp/')))
CODE = 'git+https://github.com/n4ze3m/tiny-voca@0136a9e57c904d90ea4145050bf685fe8f7d748b'  # Apache-2.0
ALIGNER, ALIGNER_VERSION = 'facebook/wav2vec2-lv-60-espeak-cv-ft', 'ae45363bf3413b374fecd9dc8bc1df0e24c3b7f4'  # Apache-2.0; only marks where each sound begins
SAVE = int(os.environ.get('SAVE', 1000))
os.makedirs(TMP, exist_ok=True)
sys.path.insert(0, TMP)
os.environ['PACK'] = TMP + 'language.xz'
result = {'sentences': []}


def say(text):
    """A line of the log that the app shows to the user."""
    print(text, flush=True)


class Plain(Exception):
    """Its text is for the user."""


def need_internet():
    found = threading.Event()

    def look():
        while not found.is_set():
            try:
                socket.getaddrinfo('pypi.org', 443)
                found.set()
            except OSError:
                time.sleep(2)

    threading.Thread(target=look, daemon=True).start()
    if found.wait(30):
        return
    raise Plain('The script has no internet, so the training cannot be loaded. Kaggle gives internet only to accounts with a confirmed phone number. '
                'Open kaggle.com/settings, find Phone verification, confirm your number, and try again.')


def load_model(start):
    """The published model the training begins from; the app names it with its checksum."""
    for attempt in range(3):
        try:
            data = urllib.request.urlopen(urllib.request.Request(start['url'], headers={'User-Agent': 'python'}), timeout=120).read()
            break
        except OSError:
            if attempt == 2:
                raise
            time.sleep(10)
    if hashlib.sha256(data).hexdigest() != start['sha256']:
        raise RuntimeError('the start model has changed')
    open(TMP + 'published.pt', 'wb').write(data)


def unpack():
    """The good recordings, and which of the two start voices is nearer: the woman's or the man's."""
    import librosa, numpy as np, soundfile as sf
    lines = glob.glob(IN + '**/lines.jsonl', recursive=True)
    if not lines:
        raise Plain('The long recordings were not found on Kaggle. Please make them again.')
    folder = os.path.dirname(lines[0])
    rows = [json.loads(line) for line in open(lines[0], encoding='utf-8')]
    if os.path.isfile(folder + '/recordings.tar'):
        with tarfile.open(folder + '/recordings.tar') as tar:
            tar.extractall(TMP + 'clips', filter='data')
        clips = TMP + 'clips/'
    else:  # Kaggle has unpacked it
        clips = os.path.dirname(glob.glob(folder + '/**/' + rows[0]['file'], recursive=True)[0]) + '/'
    pitches = []
    for row in [r for r in rows if 2 < r['seconds'] < 8][:24]:
        sound, rate = sf.read(clips + row['file'], dtype='float32')
        f0, voiced, _ = librosa.pyin(librosa.resample(sound, orig_sr=rate, target_sr=16000), fmin=60, fmax=500, sr=16000)
        pitches += list(f0[voiced])
    voice = 'F' if statistics.median(pitches or [100]) > 165 else 'M'
    return rows, clips, voice


def prepare(rows, clips, voice):
    """The spectra on all processors at once; then the package's own preparation takes them, and writes its lists."""
    os.makedirs(TMP + 'wav')
    os.makedirs(TMP + 'ready')
    jobs, parts, running = [(clips + row['file'], os.path.splitext(row['file'])[0]) for row in rows], os.cpu_count() or 1, []
    for part in range(parts):
        json.dump(jobs[part::parts], open(TMP + f'jobs{part}.json', 'w'))
        running.append(subprocess.Popen([sys.executable, '-c', f'import sys; sys.path.insert(0, {TMP!r}); import anyvoice; anyvoice.features({TMP!r}, {TMP + "jobs%d.json" % part!r})'], stdout=open(TMP + f'jobs{part}.log', 'w'),
                                        stderr=subprocess.STDOUT, env={**os.environ, 'OMP_NUM_THREADS': '1', 'OPENBLAS_NUM_THREADS': '1'}))
    shown = time.time()
    while any(process.poll() is None for process in running):
        time.sleep(1)
        if time.time() - shown > 180:
            shown = time.time()
            say(f"{len(os.listdir(TMP + 'ready'))} of {len(rows)} sentences are prepared")
    for part, process in enumerate(running):
        if process.returncode:
            raise RuntimeError('preparing failed: ' + open(TMP + f'jobs{part}.log').read()[-1500:])
    import torch
    import anyvoice
    from tiny_voca import prepare as package
    slow = package.extract

    def quick(sound, config):
        path = TMP + f'ready/{hashlib.sha256(sound.tobytes()).hexdigest()}.pt'
        return torch.load(path, weights_only=True) if os.path.exists(path) else slow(sound, config)

    package.extract, package.os.fsync = quick, lambda file: None
    json.dump({**anyvoice.C.Config().to_dict(), 'speakers': [voice]}, open(TMP + 'config.json', 'w'))
    texts = sorted({row['text'] for row in rows if len(row['text']) > 10})
    held = texts[::max(1, len(texts) // min(110, max(2, len(texts) // 10)))]  # to measure with: sentences the model does not learn
    split = {text: 'test' if number % 11 == 0 else 'validation' for number, text in enumerate(held)}
    for part in ('train', 'validation', 'test'):
        with open(TMP + part + '.in.jsonl', 'w', encoding='utf-8') as file:
            for row, (_, name) in zip(rows, jobs):
                if split.get(row['text'], 'train') == part:
                    file.write(json.dumps(dict(id=name, text=row['text'], voice_id=voice, audio=f'wav/{name}.wav', split=part), ensure_ascii=False) + '\n')
        sys.argv = ['prepare', '--inputs', TMP + part + '.in.jsonl', '--split', part, '--output', TMP + 'features', '--config', TMP + 'config.json']
        package.main()
    shutil.rmtree(TMP + 'wav')
    shutil.rmtree(TMP + 'ready')
    return [text for text, part in split.items() if part == 'validation']


def tool(name, *args):
    """A program of the package, with the sounds of this language."""
    return [sys.executable, '-u', '-c', f"import sys, runpy; sys.path.insert(0, {TMP!r}); import anyvoice; runpy.run_module('tiny_voca.{name}', run_name='__main__')", *map(str, args)]


def align(device):
    """Where each sound begins in the recordings."""
    from huggingface_hub import snapshot_download
    from pathlib import Path
    if 'NO_INSTALL' not in os.environ:
        found = Path(snapshot_download(ALIGNER, revision=ALIGNER_VERSION, allow_patterns=['*.json', 'pytorch_model.bin', 'model.safetensors']))
        (found.parent.parent / 'refs').mkdir(exist_ok=True)
        (found.parent.parent / 'refs/main').write_text(ALIGNER_VERSION)
    done = subprocess.run(tool('annotate', '--features', TMP + 'features', '--output', TMP + 'aligned', '--dataset-revision', 'voice', '--config', TMP + 'config.json', '--device', device,
                               '--min-token-probability', '0.3', '--max-weak-phone-fraction', '0.35'), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    print(done.stdout[-3000:], file=sys.stderr, flush=True)
    if done.returncode:
        raise RuntimeError('finding the sounds failed: ' + done.stdout.strip()[-800:])
    summary = json.load(open(TMP + 'aligned/summary.json'))['splits']
    counts = {part: summary[part]['accepted'] for part in summary}
    counts['rejected'], counts['reasons'] = sum(summary[part]['rejected'] for part in summary), summary['train']['rejection_reasons']
    if counts['train'] < .5 * (counts['train'] + summary['train']['rejected']) or not counts['validation']:
        raise RuntimeError(f'most recordings do not fit their sentences: {counts}')
    return counts


def load():
    """The model as it was saved last."""
    import anyvoice, torch
    state = torch.load(TMP + 'run/last.pt', map_location='cpu', weights_only=True)
    model = anyvoice.M.TinyVoca(anyvoice.C.Config.from_dict(state['config']))
    model.load_state_dict({name.removeprefix('model.'): value for name, value in state['system'].items() if name.startswith('model.')})
    return state, model.eval()


def speak(model, text):
    import anyvoice, torch
    said = anyvoice.phonemize(text)
    with torch.inference_mode():
        sound, length, _ = model.synthesize(torch.tensor([said.ids]), torch.tensor([said.stress]), torch.tensor([len(said.ids)]), torch.tensor([0]))
    return sound[0, :int(length[0])].numpy()


def examples(held):
    return sorted(held, key=lambda text: abs(len(text) - statistics.median(map(len, held)) * 1.3))[:5]


def train(steps, device, held, start):
    import tests

    def try_out():
        model = load()[1]
        return [(text, speak(model, text), 24000) for text in examples(held)[:3]]

    left = int(START + HOURS * 3600 - time.time())
    if left < 600:
        raise Plain('Preparing the recordings took all the time. Please try again.')
    process = subprocess.Popen(tool('train', '--train', TMP + 'aligned/train.jsonl', '--validation', TMP + 'aligned/validation.jsonl', '--output', TMP + 'run', '--config', TMP + 'config.json', '--device', device,
                                    '--steps', steps, '--batch-frames', 9000, '--max-batch', 32, '--learning-rate', 2e-4, '--lr-half-life', 60000, '--warmup', 50, '--teacher-hold', 1000, '--teacher-ramp', 2000,
                                    '--gan-start', 2000, '--gan-ramp', 2000, '--validation-size', 64, '--save-every', SAVE, '--keep-every', 10 ** 9, '--log-every', 50, '--max-seconds', left,
                                    '--init-from', TMP + 'start.pt', '--new-data'),
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env={**os.environ, 'CUDA_VISIBLE_DEVICES': '0' if device == 'cuda' else ''})
    begun, tail = time.time(), []
    for line in process.stdout:
        tail = (tail + [line])[-20:]
        print(line, end='', file=sys.stderr, flush=True)
        try:
            row = json.loads(line)
        except ValueError:
            continue
        step = row.get('step') or 0
        if 'validation_predicted_mel' in row:
            result['steps'], result['difference'] = step, round(row['validation_predicted_mel'], 4)
            if tests.due(step, steps):  # the trainer has just saved
                tests.hear(say, result, OUT, step, try_out, lambda path: zip_voice(load()[1], start, path))
        elif step and step % 500 == 0:
            minutes = min((time.time() - begun) / step * (steps - step), START + HOURS * 3600 - time.time()) / 60
            say(f'Step {step} of {steps}, about {max(minutes, 1):.0f} minutes left')
    if process.wait() or not os.path.exists(TMP + 'run/last.pt'):
        raise RuntimeError('training failed: ' + ''.join(tail)[-1500:])


def zip_voice(model, start, path):
    """As Tiny Voca Fast imports it."""
    from tiny_voca import export
    from pathlib import Path
    export.export(model, Path(TMP + 'model.onnx'), optimized=True)
    json.dump(export.metadata(model, TMP + 'run/last.pt'), open(TMP + 'model.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as file:
        file.write(TMP + 'model.onnx', 'model.onnx')
        file.write(TMP + 'model.json', 'model.json')
        file.writestr('NOTICE.txt', f"A voice made with Tiny Voca Voice Creator.\nIts training began from the model of {start['by']}, license {start['license']}.\n"
                                    'Training code: github.com/n4ze3m/tiny-voca, Apache-2.0. Recordings: made with VoxCPM2, Apache-2.0. Sentences: Mozilla Common Voice, CC0.\n')


def pack(voice, held, start):
    import soundfile as sf, torch
    state, model = load()
    torch.save({'step': state['step'], 'config': state['config'], 'model': model.state_dict()}, OUT + 'model.pt')  # to go on from it one day
    result['steps'] = state['step']
    for number, text in enumerate(examples(held), 1):
        sound = speak(model, text)
        sf.write(OUT + f'{number}.flac', sound / max(1, abs(sound).max() / .99), 24000)
        result['sentences'].append(dict(file=f'{number}.flac', text=text))
    zip_voice(model, start, OUT + 'voice.zip')


def run():
    need_internet()
    say('Installing Tiny Voca')
    if 'NO_INSTALL' not in os.environ:
        subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', '--no-deps', CODE], check=True)
    for name, text in FILES.items():
        open(TMP + name, 'wb').write(base64.b64decode(text))
    import torch
    if not torch.cuda.is_available() and os.environ.get('DEVICE') != 'cpu':
        raise Plain('Kaggle gave the script no GPU. Please try again later.')
    device = 'cuda' if torch.cuda.is_available() else 'cpu'
    subprocess.run([sys.executable, '-c', 'import onnx'], check=False, capture_output=True).returncode and 'NO_INSTALL' not in os.environ and subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', 'onnx'], check=True)
    import anyvoice
    start = anyvoice.PACK['start']
    load_model(start)
    say('Unpacking the recordings')
    rows, clips, voice = unpack()
    rows = [row for row in rows if hashlib.sha256(row['text'].strip().encode()).hexdigest() in anyvoice.READ]
    if not rows:
        raise Plain('The long recordings are from another version of the app. Please make them again.')
    torch.save(anyvoice.start_state(TMP + 'published.pt', voice)[1], TMP + 'start.pt')
    hours = sum(row['seconds'] for row in rows) / 3600
    say(f'Preparing {len(rows)} sentences, {hours:.1f} hours of speech')
    held = prepare(rows, clips, voice)
    say('Finding the sounds in the recordings')
    counts = align(device)
    say(f"{counts['train'] + counts['validation']} sentences are ready, {counts['rejected']} were left out")
    say('Training')
    train(STEPS, device, held, start)
    say('Packing the voice')
    pack(voice, held, start)
    result.update(voice=voice, language=anyvoice.PACK['language'], start=start['by'], counts=counts, minutes=round((time.time() - START) / 60))
    say(f"Done: the voice is ready, after {result['steps']} steps")


try:
    run()
except Exception as error:
    result['error'] = str(error) if isinstance(error, Plain) else f'{type(error).__name__}: {error}'[:500]
    say('Failed: ' + result['error'])
    traceback.print_exc()
    raise
finally:
    with open(OUT + 'result.json', 'w', encoding='utf-8') as file:
        json.dump(result, file, ensure_ascii=False, indent=1)
