# Tiny Voca Voice Creator: invents several voices from a description; the user chooses one of them.
# The app writes above this line: LANGUAGE (such as "en"), VOICES (how many), SEED, and DESCRIPTION and TEXT (what they say), both in base64.
import base64, json, re, socket, subprocess, sys, threading, time, traceback, unicodedata

OUT = '/kaggle/working/'
MODEL, REVISION = 'openbmb/VoxCPM2', '7936080b41163874f38610f46f438e2c0757f9fd'
LISTENER = 'openai/whisper-large-v3-turbo'
TRANSLATOR = 'Qwen/Qwen3-4B'  # Apache-2.0
CLEAN = 'professional studio recording, very close clean microphone, no echo, no background noise, no audible breathing, clear articulation'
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


def clean(sound, rate):
    """How loud the quietest parts are, in decibels below the speech: the lower, the less noise."""
    import numpy as np
    step = rate // 100
    loud = 10 * np.log10((sound[:len(sound) // step * step].reshape(-1, step) ** 2).mean(1) + 1e-12)
    return float(np.percentile(loud, 8) - np.percentile(loud, 90))


def to_english(description):
    """VoxCPM2 follows descriptions in English; with Russian ones the voices were of any sex and age."""
    import gc, torch
    from transformers import AutoModelForCausalLM, AutoTokenizer
    words = AutoTokenizer.from_pretrained(TRANSLATOR)
    model = AutoModelForCausalLM.from_pretrained(TRANSLATOR, torch_dtype=torch.float16).cuda().eval()
    ask = ('Translate this description of a human voice to English. Keep every detail: sex, age, character of the voice, manner of speaking. Add nothing. '
           'If the description tells the sex, begin with "a man" or "a woman", or for a child with "a boy" or "a girl". '
           'Answer with the English description only, as short phrases with commas, in one line.\n\n')
    prompt = words.apply_chat_template([{'role': 'user', 'content': ask + description}], tokenize=False, add_generation_prompt=True, enable_thinking=False)
    given = words(prompt, return_tensors='pt').to('cuda')
    with torch.inference_mode():
        answer = model.generate(**given, max_new_tokens=200, do_sample=False)
    english = words.decode(answer[0][given.input_ids.shape[1]:], skip_special_tokens=True)
    del model
    gc.collect()
    torch.cuda.empty_cache()
    return plain(english) or description


def plain(text):
    """Brackets mark the description for VoxCPM2, so it can have none inside."""
    return re.sub(r'[()\[\]（）\s]+', ' ', text).strip(' .,"')[:600]


def fits(description, pitch):
    """Whether the pitch, in Hz, can be that of the man or the woman described."""
    if re.match(r'(an? |the )?([\w-]+ ){0,3}(man|male|grandfather|uncle|gentleman)\b', description.lower()):
        return pitch < 165
    if re.match(r'(an? |the )?([\w-]+ ){0,3}(woman|female|grandmother|aunt|lady)\b', description.lower()):
        return pitch > 145
    return True


def run():
    need_internet()
    say('Installing VoxCPM2')
    subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', 'voxcpm==2.0.3'], check=True)
    import librosa, numpy as np, soundfile as sf, torch
    from huggingface_hub import snapshot_download
    from transformers import WhisperForConditionalGeneration, WhisperProcessor
    from voxcpm import VoxCPM
    if not torch.cuda.is_available():
        raise Plain('Kaggle gave the script no GPU. Please try again later.')
    text = base64.b64decode(TEXT).decode()

    say('Reading the description')
    description = to_english(plain(base64.b64decode(DESCRIPTION).decode()))
    result['description'] = description
    say('In English: ' + description)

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

    say('Loading VoxCPM2')
    model = VoxCPM.from_pretrained(snapshot_download(MODEL, revision=REVISION), load_denoiser=False, optimize=False)
    rate = model.tts_model.sample_rate
    for number in range(1, VOICES + 1):
        best = None
        for take in range(6):
            seed = (SEED + 1000 * number + take) % 2 ** 31
            torch.manual_seed(seed)
            torch.cuda.manual_seed_all(seed)
            sound = np.asarray(model.generate(text=f'({description}, {CLEAN}){text}', cfg_value=2.0, inference_timesteps=20), np.float32).ravel()
            if len(sound) < rate or not np.isfinite(sound).all():
                continue
            wrong, quiet = mistakes(text, hear(sound, rate)), clean(sound, rate)
            f0, voiced, _ = librosa.pyin(librosa.resample(sound, orig_sr=rate, target_sr=16000), fmin=55, fmax=500, sr=16000)
            pitch = float(np.median(f0[voiced])) if voiced.any() else 0
            right = fits(description, pitch)
            print(f'voice {number}, take {take}: {len(sound) / rate:.1f} s, wrong {wrong:.3f}, quiet {quiet:.0f} dB, pitch {pitch:.0f}, {"fits" if right else "does not fit"}', file=sys.stderr, flush=True)
            score = 100 * wrong + max(quiet, -55) + 200 * (not right)
            if best is None or score < best[0]:
                best = (score, wrong, quiet, sound, pitch)
            if right and wrong < .05 and (quiet < -45 or take >= 2):
                break
        if best is None:
            say(f'Voice {number} did not work')
            continue
        name = f"{len(result['sentences']) + 1}.flac"
        sound = best[3]
        loud = np.abs(sound) > .02 * np.abs(sound).max()
        sound = sound * min(.08 / np.sqrt((sound[loud] ** 2).mean()), .95 / np.abs(sound).max())  # all equally loud, to be compared fairly
        sf.write(OUT + name, sound, rate)
        result['sentences'].append(dict(file=name, text=text, wrong=round(best[1], 3), quiet=round(best[2]), pitch=round(best[4])))
        say(f'Voice {number} of {VOICES} is ready')
    if not result['sentences']:
        raise RuntimeError('no speech came out')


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
