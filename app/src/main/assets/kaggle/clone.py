# Tiny Voca Voice Creator: clones a voice from the recordings in the private dataset and reads a few test sentences with it.
# The app writes LANGUAGE (such as "en") and TAKES (how many sentences to read) above this line.
# For pieces of old recordings it also writes TEXTS, the sentences to read; those pieces come with the best one first.
import base64, glob, json, os, re, socket, subprocess, sys, threading, time, traceback, unicodedata

OUT = '/kaggle/working/'
MODEL, REVISION = 'openbmb/VoxCPM2', '7936080b41163874f38610f46f438e2c0757f9fd'
LISTENER = 'openai/whisper-large-v3-turbo'
LEAST, MOST = 8, 20  # seconds of recordings that the voice is cloned from
TEXTS = globals().get('TEXTS')
result = {'sentences': []}


def say(text):
    """A line of the log that the app shows to the user."""
    print(text, flush=True)


def letters(text):
    return re.sub(r'[\W_]+', '', unicodedata.normalize('NFKC', text).lower())


def mistakes(text, heard):
    """The share of letters that are wrong: 0 is perfect."""
    a, b = letters(text), letters(heard)
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            last, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, last + (x != y))
    return row[-1] / max(1, len(a))


class Plain(Exception):
    """Its text is for the user."""


def need_internet():
    """Kaggle runs the script without internet, and says nothing, when the account's phone number is not confirmed."""
    found = threading.Event()

    def look():
        while not found.is_set():
            try:
                socket.getaddrinfo('pypi.org', 443)
                found.set()
            except OSError:
                time.sleep(2)

    threading.Thread(target=look, daemon=True).start()  # without internet one look takes half a minute on Kaggle
    if found.wait(30):
        return
    raise Plain('The script has no internet, so VoxCPM2 cannot be loaded. Kaggle gives internet only to accounts with a confirmed phone number. '
                'Open kaggle.com/settings, find Phone verification, confirm your number, and try again.')


def run():
    need_internet()
    say('Installing VoxCPM2')
    subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', 'voxcpm==2.0.3'], check=True)
    import librosa, numpy as np, soundfile as sf, torch
    from huggingface_hub import snapshot_download
    from transformers import WhisperForConditionalGeneration, WhisperProcessor
    from voxcpm import VoxCPM
    assert torch.cuda.is_available(), 'no GPU'

    say('Loading the speech recognizer')
    processor = WhisperProcessor.from_pretrained(LISTENER)
    listener = WhisperForConditionalGeneration.from_pretrained(LISTENER, torch_dtype=torch.float16).cuda().eval()
    spoken = {'nb': 'no', 'fil': 'tl'}.get(LANGUAGE, LANGUAGE)

    def hear(sound, rate):
        sound = librosa.resample(sound, orig_sr=rate, target_sr=16000)
        features = processor(sound, sampling_rate=16000, return_tensors='pt').input_features.cuda().half()
        with torch.inference_mode():
            ids = listener.generate(features, language=spoken, task='transcribe', max_new_tokens=200)
        return processor.batch_decode(ids, skip_special_tokens=True)[0].strip()

    table = glob.glob('/kaggle/input/**/metadata.csv', recursive=True)[0]
    takes = []
    for line in open(table, encoding='utf-8'):
        name, text = line.rstrip('\n').split('|', 1)
        sound, rate = sf.read(os.path.join(os.path.dirname(table), 'wavs', name + '.wav'), dtype='float32')
        heard = hear(sound, rate)
        takes.append(dict(name=name, text=text, sound=sound, seconds=len(sound) / rate, wrong=mistakes(text, heard)))
        say('Recording %s: %.1f seconds, %d%% of the letters understood' % (name, takes[-1]['seconds'], 100 * max(0, 1 - takes[-1]['wrong'])))

    # The sample: the recordings that were read most exactly, long ones before short ones
    sample = []
    for take in sorted(takes, key=lambda t: (round(t['wrong'], 1), 0 if TEXTS else t['seconds'] < 2, 0 if TEXTS else -t['seconds'])):
        length = sum(t['seconds'] for t in sample)
        if length >= LEAST:
            break
        if not sample or length + take['seconds'] <= MOST:
            sample.append(take)
    pause = np.zeros(int(rate * .25), np.float32)
    sf.write('/tmp/sample.wav', np.concatenate([x for t in sample for x in (t['sound'], pause)]), rate)
    said = ' '.join(t['text'] for t in sample)
    result['sample_seconds'] = sum(t['seconds'] for t in sample)
    result['sample'] = [t['name'] for t in sample]

    say('Cloning from %.0f seconds of your best recordings' % result['sample_seconds'])
    say('Loading VoxCPM2')
    voice = VoxCPM.from_pretrained(snapshot_download(MODEL, revision=REVISION), load_denoiser=False, optimize=False)
    out_rate = voice.tts_model.sample_rate
    # Sentences the user has read too, so that both can be compared, but none of the sample; the longer ones tell more
    rest = [t for t in takes if t not in sample] or takes
    chosen = sorted(sorted(rest, key=lambda t: -len(t['text']))[:TAKES], key=lambda t: t['name'])
    if TEXTS:
        chosen = [dict(name='', text=text) for text in base64.b64decode(TEXTS).decode().split('\n')]
    for number, take in enumerate(chosen, 1):
        best = None
        for seed in (1, 2, 3):
            torch.manual_seed(seed)
            torch.cuda.manual_seed_all(seed)
            sound = np.asarray(voice.generate(text=take['text'], reference_wav_path='/tmp/sample.wav', prompt_wav_path='/tmp/sample.wav',
                                              prompt_text=said, cfg_value=2.0, inference_timesteps=10), np.float32).ravel()
            wrong = mistakes(take['text'], hear(sound, out_rate)) if len(sound) > out_rate // 5 and np.isfinite(sound).all() else 9
            if best is None or wrong < best[0]:
                best = (wrong, sound)
            if wrong < .1:
                break
        assert best[0] < 9, 'no speech came out'
        sf.write(OUT + f'{number}.flac', best[1], out_rate)
        result['sentences'].append(dict(file=f'{number}.flac', recording=take['name'], text=take['text'], wrong=round(best[0], 3)))
        say('Test sentence %d of %d is ready' % (number, len(chosen)))


try:
    run()
    say('Done')
except Exception as error:
    result['error'] = str(error) if isinstance(error, Plain) else f'{type(error).__name__}: {error}'[:500]
    say('Failed: ' + result['error'])
    traceback.print_exc()
    raise
finally:
    with open(OUT + 'result.json', 'w', encoding='utf-8') as file:
        json.dump(result, file, ensure_ascii=False, indent=1)
