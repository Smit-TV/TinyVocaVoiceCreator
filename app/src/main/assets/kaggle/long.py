# Tiny Voca Voice Creator: a cloned voice reads hours of sentences, a recognizer checks each, and the good ones are kept for the training.
# The app writes above this line: LANGUAGE ("en", "ru"...), SAMPLE (the recordings the clone was made from, or the file of the chosen voice), HOURS, and FILES (gen.py, good.py, and choose.py or the file of the language).
import base64, glob, json, os, re, shutil, socket, subprocess, sys, tarfile, threading, time, traceback, urllib.request

START = time.time()
OUT, TMP = '/kaggle/working/', '/kaggle/tmp/'
WORK = TMP + 'work/'
MORE = max(1, HOURS / 5.5)
READ_UNTIL, CHECK_UNTIL = START + 80 * 60 * MORE, START + 100 * 60 * MORE  # seconds; to spare the user's GPU hours when something is slow
TEXTS = 'https://raw.githubusercontent.com/common-voice/common-voice/913cb7a6eedc177d07eeef9b3ea3191072d5baaf/server/data/'  # CC0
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
    raise Plain('The script has no internet, so VoxCPM2 cannot be loaded. Kaggle gives internet only to accounts with a confirmed phone number. '
                'Open kaggle.com/settings, find Phone verification, confirm your number, and try again.')


def rows(path):
    return [json.loads(line) for line in open(path, encoding='utf-8') if line.endswith('\n')] if os.path.exists(path) else []


def make_sample():
    """The same sample the user has heard: clone.py makes it in the same way. For a voice from a description, the one that was chosen."""
    import numpy as np, soundfile as sf
    if isinstance(SAMPLE, str):
        made = glob.glob('/kaggle/input/**/result.json', recursive=True)[0]
        text = next(s['text'] for s in json.load(open(made, encoding='utf-8'))['sentences'] if s['file'] == SAMPLE)
        sound, rate = sf.read(os.path.join(os.path.dirname(made), SAMPLE), dtype='float32')
        sf.write(TMP + 'sample.wav', sound, rate)
        json.dump({'text': text}, open(TMP + 'sample.json', 'w'), ensure_ascii=False)
        return
    table = glob.glob('/kaggle/input/**/metadata.csv', recursive=True)[0]
    texts = dict(line.rstrip('\n').split('|', 1) for line in open(table, encoding='utf-8'))
    parts = []
    for name in SAMPLE:
        sound, rate = sf.read(os.path.join(os.path.dirname(table), 'wavs', name + '.wav'), dtype='float32')
        parts += [sound, np.zeros(int(rate * .25), np.float32)]
    sf.write(TMP + 'sample.wav', np.concatenate(parts), rate)
    json.dump({'text': ' '.join(texts[name] for name in SAMPLE)}, open(TMP + 'sample.json', 'w'), ensure_ascii=False)


def make_lists(parts):
    if 'language.xz' in FILES:  # the sentences the training knows how to say
        import lzma
        lines = [line[0] for line in json.load(lzma.open(WORK + 'language.xz', 'rt', encoding='utf-8'))['lines']]
    else:
        os.makedirs(TMP + 'texts/raw', exist_ok=True)
        for source, name in (('en/sentence-collector.txt', 'en-sentence-collector.txt'), ('ru/sentence-collector.txt', 'ru-sentence-collector.txt'), ('en/wiki.en.rerun-2021-11.txt', 'en-wiki.txt')):
            urllib.request.urlretrieve(TEXTS + source, TMP + 'texts/raw/' + name)
        subprocess.run([sys.executable, WORK + 'choose.py'], cwd=TMP, check=True, stdout=subprocess.DEVNULL)
        lines = json.load(open(TMP + f'texts/{LANGUAGE}-man.json', encoding='utf-8'))
    for part in range(parts):
        json.dump(lines[part::parts], open(WORK + f'part{part}.json', 'w'), ensure_ascii=False)


def read_all(parts):
    """One reader on each GPU; one that breaks off is started again, with smaller groups, and goes on where it was."""
    target = HOURS * 3600 / parts
    tries, ends, running, shown = [0] * parts, [None] * parts, {}, 0

    def go(part):
        return subprocess.Popen([sys.executable, 'gen.py', f'part{part}', '0', str(READ_UNTIL), str(CHECK_UNTIL)], cwd=WORK, stdout=open(WORK + f'part{part}.log', 'a'), stderr=subprocess.STDOUT,
                                env={**os.environ, 'CUDA_VISIBLE_DEVICES': str(part), 'TRANSFORMERS_VERBOSITY': 'error', 'DT': 'float16', 'BS': str(24 // (tries[part] + 1)), 'WIN': '1200',
                                     'LANG2': LANGUAGE, 'TARGET': str(target)})

    for part in range(parts):
        running[part] = go(part)
        time.sleep(25)  # not both models into the memory at once
    while running and time.time() < CHECK_UNTIL + 300:
        for part in list(running):
            code = running[part].poll()
            if code is None:
                continue
            del running[part]
            ends[part] = code
            tries[part] += 1
            if code and tries[part] < 4 and time.time() < CHECK_UNTIL - 120:
                print(open(WORK + f'part{part}.log').read()[-1500:], file=sys.stderr, flush=True)
                say(f'Reader {part + 1} broke off and starts again')
                running[part] = go(part)
        if time.time() - shown > 120:
            shown = time.time()
            seconds = sum(row.get('seconds', 0) for part in range(parts) for row in rows(WORK + f'part{part}.jsonl'))
            checked = sum(len(rows(WORK + f'part{part}.heard.jsonl')) for part in range(parts))
            if seconds:
                say(f'{seconds / 3600:.1f} of {HOURS} hours are read' + (f', {checked} sentences are checked' if checked else ''))
        time.sleep(3)
    for process in running.values():
        process.kill()
    for part in range(parts):
        print(open(WORK + f'part{part}.log').read()[-2500:], file=sys.stderr, flush=True)
    if not any(code == 0 for code in ends):
        raise RuntimeError('reading failed: ' + open(WORK + 'part0.log').read().strip().split('\n')[-1])


def keep_good(parts):
    sys.path.insert(0, WORK)
    from good import differs, words
    import statistics
    every, heard = [], {}
    for part in range(parts):
        every += [dict(row, part=part) for row in rows(WORK + f'part{part}.jsonl') if 'file' in row]
        heard.update({(part, row['i']): row['heard'] for row in rows(WORK + f'part{part}.heard.jsonl')})
    LONG = 12 if LANGUAGE in ('zh', 'ja', 'ko') else 40  # letters that say more than others
    pace = statistics.median([len(row['text']) / row['seconds'] for row in every if len(row['text']) > LONG] or [15])
    good, dropped = [], {}
    for row in every:
        text, hear = row['text'], heard.get((row['part'], row['i']))
        why = 'not checked' if hear is None else differs(text, hear, LANGUAGE)
        if not why and not .35 <= row['seconds'] <= 16:
            why = 'length'
        if not why and len(text) > LONG and not .55 < len(text) / row['seconds'] / pace < 1.7:
            why = 'pace'
        if why:
            dropped[why] = dropped.get(why, 0) + 1
            print('dropped:', why, '|', text, '|', hear, file=sys.stderr)
        else:
            good.append(row)
    with open(OUT + 'lines.jsonl', 'w', encoding='utf-8') as file, tarfile.open(OUT + 'recordings.tar', 'w') as tar:
        for row in good:
            file.write(json.dumps({k: row[k] for k in ('file', 'text', 'seconds')}, ensure_ascii=False) + '\n')
            tar.add(TMP + 'clips/' + row['file'], row['file'])
    hours = sum(row['seconds'] for row in good) / 3600
    result.update(hours=round(hours, 2), kept=len(good), recorded=len(every), dropped=dropped)
    if not good:
        raise RuntimeError(f'no good sentences, dropped: {dropped}')
    # Five examples from the whole time, a question and an exclamation among them
    middle = [row for row in good if LONG * .6 <= len(row['text']) <= LONG * 2.8] or good
    chosen = [next((row for row in middle if row['text'][-1] in ends), None) for ends in ('?？؟;' if LANGUAGE == 'el' else '?？؟', '!！')]
    plain = [row for row in middle if row not in chosen]
    chosen = [row for row in chosen if row] + [plain[k * len(plain) // 3] for k in range(3) if plain]
    for number, row in enumerate(chosen, 1):
        shutil.copy(TMP + 'clips/' + row['file'], OUT + f'{number}.flac')
        result['sentences'].append(dict(file=f'{number}.flac', text=row['text']))


def run():
    need_internet()
    say('Installing VoxCPM2')
    subprocess.run([sys.executable, '-m', 'pip', 'install', '-q', 'voxcpm==2.0.3'], check=True)
    import torch
    parts = torch.cuda.device_count()
    if not parts:
        raise Plain('Kaggle gave the script no GPU. Please try again later.')
    os.makedirs(WORK, exist_ok=True)
    for name, text in FILES.items():
        open(WORK + name, 'wb').write(base64.b64decode(text))
    make_sample()
    say('Choosing the sentences')
    make_lists(parts)
    say(f'Reading on {parts} GPU' + 's' * (parts > 1))
    read_all(parts)
    say('Keeping the good sentences')
    keep_good(parts)
    say(f"Done: {result['hours']} hours of speech, {result['kept']} of {result['recorded']} sentences are good")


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
