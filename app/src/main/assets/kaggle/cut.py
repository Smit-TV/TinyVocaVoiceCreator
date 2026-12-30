# Tiny Voca Voice Creator: finds the speech in old recordings from the private dataset, cuts it into pieces, writes down what is said and keeps the cleanest pieces.
# The app writes LANGUAGE (such as "en") above this line. The pieces are numbered from the best one on; the user hears them before anything is cloned.
import glob, json, os, re, socket, subprocess, sys, threading, time, traceback

OUT, IN = os.environ.get('OUT', '/kaggle/working/'), os.environ.get('IN', '/kaggle/input/')
LISTENER = os.environ.get('LISTENER', 'openai/whisper-large-v3-turbo')
RATE = 24000
SHORTEST, LONGEST = 2.5, 14  # seconds of a piece
CANDIDATES, KEPT = 120, 20   # so many of the cleanest pieces are written down; so many are shown to the user
result = {'sentences': []}


def say(text):
    """A line of the log that the app shows to the user."""
    print(text, flush=True)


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

    threading.Thread(target=look, daemon=True).start()
    if found.wait(30):
        return
    raise Plain('The script has no internet, so it cannot load what it needs. Kaggle gives internet only to accounts with a confirmed phone number. '
                'Open kaggle.com/settings, find Phone verification, confirm your number, and try again.')


def load(path):
    """Any sound file as mono floats; None when it cannot be read."""
    import numpy as np
    done = subprocess.run(['ffmpeg', '-v', 'error', '-nostdin', '-protocol_whitelist', 'file', '-i', path, '-vn', '-ac', '1', '-ar', str(RATE), '-f', 'f32le', '-'], capture_output=True)
    sound = np.frombuffer(done.stdout[:len(done.stdout) // 4 * 4], np.float32)
    if len(sound) < RATE // 2:
        print(done.stderr.decode(errors='replace')[-500:], file=sys.stderr, flush=True)
        return None
    return np.nan_to_num(sound)


def pieces(regions):
    """Speech with short pauses belongs together, up to LONGEST; (start, end) in seconds."""
    out = []
    for start, end in regions:
        if out and start - out[-1][1] < .6 and end - out[-1][0] <= LONGEST:
            out[-1][1] = end
        else:
            out.append([start, end])
    return [(a, b) for a, b in out if SHORTEST <= b - a <= LONGEST + 1]


def quality(sound):
    """(how far the speech stands above the noise in dB, how much of the high sounds is there from 0 to 1, the share of overloaded samples)"""
    import numpy as np
    size = RATE // 50
    frames = sound[:len(sound) // size * size].reshape(-1, size)
    level = 10 * np.log10((frames ** 2).mean(1) + 1e-9)
    speech, noise = np.percentile(level, 80), np.percentile(level, 5)
    loud = frames[level > speech - 12] * np.hanning(size)
    power = (np.abs(np.fft.rfft(loud, axis=1)) ** 2).mean(0)
    hertz = np.fft.rfftfreq(size, 1 / RATE)
    high = 10 * np.log10((power[(hertz > 4500) & (hertz < 7500)].mean() + 1e-12) / (power[(hertz > 200) & (hertz < 3000)].mean() + 1e-12))
    top = np.abs(sound).max()
    clipped = float((np.abs(sound) > .985 * top).mean()) if top > .3 else 0.
    return float(speech - noise), float(np.clip((high + 55) / 25, 0, 1)), clipped


def polish(sound):
    """Rumble out, all pieces equally loud. The noise stays: taking it out would change the voice."""
    import numpy as np
    from scipy.signal import butter, sosfiltfilt
    sound = sosfiltfilt(butter(2, 60, 'highpass', fs=RATE, output='sos'), sound)
    size = RATE // 50
    level = np.sqrt((sound[:len(sound) // size * size].reshape(-1, size) ** 2).mean(1))
    gain = min(.1 / max(np.percentile(level, 80), 1e-6), .89 / max(np.abs(sound).max(), 1e-6), 16)
    edge = np.minimum(1, np.minimum(np.arange(len(sound)), np.arange(len(sound))[::-1]) / (RATE * .01))
    return (sound * gain * edge).astype(np.float32)


def odd(text, seconds):
    """What a recognizer writes when it did not understand: nothing, the same again and again, or more than anybody can say."""
    letters = re.sub(r'[\W_]+', '', text.lower())
    words = text.lower().split()
    return len(letters) < 2 * seconds or len(letters) > 28 * seconds or (len(words) > 7 and len(set(words)) < len(words) * .45) or bool(re.search(r'(.{1,12})\1{4,}', letters))


def run():
    if 'NO_INSTALL' not in os.environ:
        need_internet()
        say('Installing the speech finder')
        subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', '--no-deps', 'silero-vad==6.2.1'], check=True)
    import librosa, numpy as np, soundfile as sf, torch
    from silero_vad import get_speech_timestamps, load_silero_vad
    from transformers import WhisperForConditionalGeneration, WhisperProcessor

    files = sorted(path for path in glob.glob(IN + '**/old/*', recursive=True) if os.path.isfile(path))
    if not files:
        raise Plain('The recordings did not arrive on Kaggle. Please try again.')
    finder = load_silero_vad()
    found, unread, spoken = [], 0, 0.
    for number, path in enumerate(files, 1):
        sound = load(path)
        if sound is None:
            unread += 1
            say(f'Recording {number} of {len(files)}: this file could not be read')
            continue
        low = librosa.resample(sound, orig_sr=RATE, target_sr=16000)
        low = low / max(np.abs(low).max(), 1e-3) * .9  # quiet recordings too
        finder.reset_states()
        regions = [(r['start'] / 16000, r['end'] / 16000) for r in get_speech_timestamps(torch.from_numpy(low), finder, min_silence_duration_ms=250, speech_pad_ms=120, max_speech_duration_s=LONGEST)]
        seconds = sum(b - a for a, b in regions)
        spoken += seconds
        say(f'Recording {number} of {len(files)}: {len(sound) / RATE / 60:.1f} minutes, {seconds:.0f} seconds of speech')
        for a, b in pieces(regions):
            piece = sound[int(a * RATE):int(b * RATE)].copy()
            above, high, clipped = quality(piece)
            found.append(dict(sound=piece, seconds=len(piece) / RATE, above=above, score=min(above, 40) + 8 * high - 300 * min(clipped, .05) + min(len(piece) / RATE, 8) * .5))
    result.update(files=len(files), unread=unread, speech=round(spoken))
    if unread == len(files):
        raise Plain('None of the recordings could be read. Please choose other files.')
    if not found:
        raise Plain('No piece of clear speech was found. Please choose recordings where one person speaks for longer than a few seconds.')

    say('Loading the speech recognizer')
    device = 'cuda' if torch.cuda.is_available() else 'cpu'
    kind = torch.float16 if device == 'cuda' else torch.float32
    processor = WhisperProcessor.from_pretrained(LISTENER)
    listener = WhisperForConditionalGeneration.from_pretrained(LISTENER, torch_dtype=kind).to(device).eval()
    settings = listener.generation_config
    language = {'nb': 'no', 'fil': 'tl'}.get(LANGUAGE, LANGUAGE)
    tongues = torch.tensor(sorted(settings.lang_to_id.values()), device=device)
    mine = tongues.tolist().index(settings.lang_to_id[f'<|{language}|>'])

    found.sort(key=lambda p: -p['score'])
    say(f'{len(found)} pieces of speech; writing down the {min(len(found), CANDIDATES)} cleanest ones')
    good, dropped = [], {'other language': 0, 'not understood': 0}
    for number, piece in enumerate(found[:CANDIDATES], 1):
        low = librosa.resample(piece['sound'], orig_sr=RATE, target_sr=16000)
        features = processor(low / max(np.abs(low).max(), 1e-3) * .9, sampling_rate=16000, return_tensors='pt').input_features.to(device, kind)
        with torch.inference_mode():
            first = listener(features, decoder_input_ids=torch.tensor([[settings.decoder_start_token_id]], device=device)).logits[0, -1, tongues].float().softmax(0)
            if first[mine] < .1:
                dropped['other language'] += 1
                continue
            made = listener.generate(features, language=language, task='transcribe', max_new_tokens=200, return_dict_in_generate=True, output_scores=True)
        text = re.sub(r'\s+', ' ', processor.batch_decode(made.sequences, skip_special_tokens=True)[0]).replace('|', ' ').strip()
        sure = float(torch.stack([s[0].float().log_softmax(-1).max() for s in made.scores]).mean()) if made.scores else -9.
        if sure < -.7 or odd(text, piece['seconds']):
            dropped['not understood'] += 1
            continue
        good.append(dict(piece, text=text, score=piece['score'] + 25 * sure))
        if number % 10 == 0:
            say(f'{number} pieces are written down')
        if len(good) >= 2 * KEPT and number >= 3 * KEPT:
            break
    say(f"{len(good)} pieces are usable; {dropped['other language']} were in another language and {dropped['not understood']} were not understood")
    if not good:
        raise Plain('There is speech in the recordings, but none of it could be understood well enough in the language of this voice. Please check the language, or choose clearer recordings.')

    good.sort(key=lambda p: -p['score'])
    for number, piece in enumerate(good[:KEPT], 1):
        name = '%05d.wav' % number
        sf.write(OUT + name, polish(piece['sound']), RATE, subtype='PCM_16')
        noise = 0 if piece['above'] >= 28 else 1 if piece['above'] >= 18 else 2
        result['sentences'].append(dict(file=name, text=piece['text'], seconds=round(piece['seconds'], 1), noise=noise, above=round(piece['above'], 1)))
    say(f"The best {len(result['sentences'])} pieces are ready, {sum(s['seconds'] for s in result['sentences']):.0f} seconds of speech")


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
