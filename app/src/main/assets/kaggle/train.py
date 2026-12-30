# Tiny Voca Voice Creator: teaches a Russian Tiny Voca model the cloned voice, from the long recordings, and packs it for Tiny Voca Fast.
# The app writes above this line: STEPS and HOURS (the training stops then, even if steps are left), and FILES (pitch.py and tests.py).
import base64, glob, json, os, shutil, socket, statistics, subprocess, sys, tarfile, threading, time, traceback, zipfile

START = time.time()
IN, OUT, TMP = (os.environ.get(name, usual) for name, usual in (('IN', '/kaggle/input/'), ('OUT', '/kaggle/working/'), ('TMP', '/kaggle/tmp/')))
CODE = 'tiny-voca-ru[train,torch] @ git+https://github.com/yilbegan/tiny-voca-ru@ce5da767253437bc7dba4c1bf1d6cfc11091b865'  # Apache-2.0
MODEL, MODEL_FILES = 'egnch/tiny-voca-ru', {'model.safetensors': '474af80d8c9b016089dc2a5343bd5e64319290f954cfc9788726ef6694eb90a7', 'config.json': None, 'LICENSE': None, 'NOTICE': None}
SAVE = int(os.environ.get('SAVE', 1000))
PHRASES = ['Привет! Это мой голос в приложении Tiny Voca.', 'Она подошла к окну и долго смотрела на дождь.', 'Вы хотите сохранить изменения в этом документе перед закрытием?',
           'Настройки, флажок, отмечено.', 'Встречу перенесли на 15:30, 14 марта.', 'Да. Нет. Назад. Поиск.']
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


def load_model():
    import hashlib
    from huggingface_hub import hf_hub_download
    for name, sha in MODEL_FILES.items():
        path = shutil.copy(hf_hub_download(MODEL, name), TMP + 'start/' + name)
        if sha and hashlib.sha256(open(path, 'rb').read()).hexdigest() != sha:
            raise RuntimeError('the start model has changed')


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


PREPARE = '''import sys, torch
sys.path.insert(0, sys.argv[3])
import pitch
pitch.instead()
torch.set_num_threads(1)
from tiny_voca_ru.train import prepare
print(prepare.prepare_dataset(sys.argv[1] + '/metadata.jsonl', sys.argv[1], stress='full', device=sys.argv[2])['counts'], flush=True)'''


def prepare(rows, clips, voice, devices):
    """The package's own preparation, in several parts at once, put together to one data set."""
    parts = max(1, min(4, os.cpu_count() or 1, len(rows) // 20))
    data = TMP + 'data/'
    os.makedirs(data + 'features')
    texts = sorted({row['text'] for row in rows if len(row['text']) > 30})
    held = set(texts[::max(1, len(texts) // 100)])  # to measure with: sentences the model does not learn
    running = []
    for part in range(parts):
        folder = f'{TMP}part{part}'
        os.makedirs(folder)
        mine = rows[part::parts]
        with open(folder + '/metadata.jsonl', 'w', encoding='utf-8') as file:
            for row in mine:
                file.write(json.dumps(dict(id=row['file'], text=row['text'], audio=clips + row['file'], speaker=voice, split='validation' if row['text'] in held else 'train'), ensure_ascii=False) + '\n')
        log = open(folder + '/log', 'w')
        running.append(subprocess.Popen([sys.executable, '-c', PREPARE, folder, devices[part % len(devices)], TMP], stdout=log, stderr=subprocess.STDOUT, env={**os.environ, 'OMP_NUM_THREADS': '1', 'OPENBLAS_NUM_THREADS': '1'}))
    shown = time.time()
    while any(p.poll() is None for p in running):
        time.sleep(1)
        if time.time() - shown > 180:
            shown = time.time()
            done = sum(len(glob.glob(f'{TMP}part{part}/features/*.pt')) for part in range(parts))
            say(f'{done} of {len(rows)} sentences are prepared')
    counts = dict(train=0, validation=0, rejected=0)
    for part, process in enumerate(running):
        folder = f'{TMP}part{part}'
        if process.returncode:
            raise RuntimeError('preparing failed: ' + open(folder + '/log').read()[-1500:])
        manifest = json.load(open(folder + '/manifest.json'))
        for name in os.listdir(folder + '/features'):
            os.rename(f'{folder}/features/{name}', f'{data}features/{name}')
        for name in counts:
            counts[name] += manifest['counts'][name]
            with open(f'{data}{name}.jsonl', 'a', encoding='utf-8') as file:
                file.write(open(f'{folder}/{name}.jsonl', encoding='utf-8').read())
    manifest['counts'] = counts
    json.dump(manifest, open(data + 'manifest.json', 'w'), ensure_ascii=False)
    return data, counts


def train(data, voice, device):
    """Returns the step that was saved last."""
    sys.path.insert(0, TMP)
    import tests

    def try_out():
        import soundfile as sf
        from tiny_voca_ru import Synthesizer
        model = Synthesizer(shutil.copytree(TMP + 'run/inference', TMP + 'heard', dirs_exist_ok=True))
        for text in PHRASES[:3]:
            model.save_wav(text, TMP + 'test.wav', voice=voice, stress='full')
            yield (text, *sf.read(TMP + 'test.wav', dtype='float32'))

    process = subprocess.Popen([sys.executable, '-u', '-m', 'tiny_voca_ru.train.train', '--data-dir', data, '--output', TMP + 'run', '--device', device, '--steps', str(STEPS), '--learning-rate', '2e-4',
                                '--warmup', '50', '--save-every', str(SAVE), '--log-every', '50', '--init-from', TMP + 'start', '--init-voice', voice],
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env={**os.environ, 'CUDA_VISIBLE_DEVICES': '0' if device == 'cuda' else ''})
    begun, saved, tail = time.time(), 0, []
    for line in process.stdout:
        tail = (tail + [line])[-20:]
        print(line, end='', file=sys.stderr, flush=True)
        try:
            row = json.loads(line)
        except ValueError:
            continue
        step = row.get('step') or 0
        if step and step % 500 == 0 and 'validation_predicted_mel' not in row:
            left = min((time.time() - begun) / step * (STEPS - step), START + HOURS * 3600 - time.time()) / 60
            say(f'Step {step} of {STEPS}, about {max(left, 1):.0f} minutes left')
        if 'validation_predicted_mel' in row:  # the trainer has just saved
            saved = step
            result['steps'], result['difference'] = step, round(row['validation_predicted_mel'], 4)
            if tests.due(step, STEPS):
                tests.hear(say, result, OUT, step, try_out, lambda path: zip_voice(shutil.copytree(TMP + 'run/inference', TMP + 'heard', dirs_exist_ok=True), path))
            if time.time() + (time.time() - begun) / step * SAVE > START + HOURS * 3600 and step < STEPS:
                say(f'The time is over, stopping at step {step}')
                process.terminate()
                process.wait()
                return saved
    if process.wait() or not saved:
        raise RuntimeError('training failed: ' + ''.join(tail)[-1500:])
    return saved


def zip_voice(model, path):
    """As Tiny Voca Fast imports it."""
    from tiny_voca_ru.export import export_onnx
    model_onnx, about = export_onnx(model, TMP + 'onnx')
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as file:
        file.write(model_onnx, 'model.onnx')
        file.write(about, 'model.json')
        for name in ('LICENSE', 'NOTICE'):
            file.write(TMP + 'start/' + name, name)


def pack(voice, step):
    import soundfile as sf
    from tiny_voca_ru import Synthesizer
    model = TMP + 'run/inference'
    speak = Synthesizer(model)
    for number, text in enumerate(PHRASES, 1):
        speak.save_wav(text, TMP + 'phrase.wav', voice=voice, stress='full')
        sound, rate = sf.read(TMP + 'phrase.wav', dtype='float32')
        sf.write(OUT + f'{number}.flac', sound, rate)
        result['sentences'].append(dict(file=f'{number}.flac', text=text))
    zip_voice(model, OUT + 'voice.zip')
    shutil.copytree(model, OUT + 'model')  # to go on from it one day


def run():
    need_internet()
    say('Installing Tiny Voca')
    if 'NO_INSTALL' not in os.environ:
        subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', CODE], check=True)
    import torch
    cards = torch.cuda.device_count()
    if not cards and os.environ.get('DEVICE') != 'cpu':
        raise Plain('Kaggle gave the script no GPU. Please try again later.')
    os.makedirs(TMP + 'start', exist_ok=True)
    for name, text in FILES.items():
        open(TMP + name, 'wb').write(base64.b64decode(text))
    load_model()
    say('Unpacking the recordings')
    rows, clips, voice = unpack()
    hours = sum(row['seconds'] for row in rows) / 3600
    say(f'Preparing {len(rows)} sentences, {hours:.1f} hours of speech')
    data, counts = prepare(rows, clips, voice, [f'cuda:{card}' for card in range(cards)] or ['cpu'])
    say(f"{counts['train'] + counts['validation']} sentences are ready, {counts['rejected']} were left out")
    say('Training')
    step = train(data, voice, 'cuda' if cards else 'cpu')
    say('Packing the voice')
    pack(voice, step)
    result.update(voice=voice, counts=counts, minutes=round((time.time() - START) / 60))
    say(f'Done: the voice is ready, after {step} steps')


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
