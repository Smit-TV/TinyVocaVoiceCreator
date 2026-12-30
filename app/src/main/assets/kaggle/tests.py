"""Test sentences in the middle of a training. Kaggle gives a script's files out only when it ends, but its log at once: so the sound goes into the log, and the app takes it from there.
A test that fails must never stop the training."""
import base64, json, os, subprocess, sys
EVERY = int(os.environ.get('EVERY', 3000))  # steps
PART = 8000  # letters of sound in one line of the log


def due(step, steps):
    """Not at the end: the finished voice is heard then."""
    return step and step % EVERY == 0 and step < steps


def give(out, step, number, text, sound, rate):
    """`sound`: numbers from -1 to 1. Returns what result.json says about it."""
    import numpy as np
    sound = np.asarray(sound, dtype='float32')
    name = f'test-{step}-{number}.ogg'
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 'f32le', '-ar', str(rate), '-ac', '1', '-i', '-', '-c:a', 'libopus', '-b:a', '32k', out + name],
                   input=(sound / max(1, abs(sound).max() / .99)).tobytes(), check=True)
    data = base64.b64encode(open(out + name, 'rb').read()).decode()
    parts = [data[k:k + PART] for k in range(0, len(data), PART)]
    for k, part in enumerate(parts):
        print('TEST ' + json.dumps(dict(step=step, file=name, text=text, part=k, of=len(parts), data=part)), flush=True)
    return dict(step=step, file=name, text=text)


def hear(say, result, out, step, speak, keep):
    """`speak()` gives text, sound and rate of a few sentences; `keep(path)` packs the voice as it is now, for a user who likes this step best."""
    try:
        made = [give(out, step, number, *spoken) for number, spoken in enumerate(speak(), 1)]
        result.setdefault('tests', []).extend(made)
        say(f'Test sentences of step {step} are ready')
    except Exception as error:
        print('no test sentences:', type(error).__name__, error, file=sys.stderr, flush=True)
    name = f'voice-{step}.zip'
    try:
        keep(out + name + '.part')
        os.replace(out + name + '.part', out + name)
        result.setdefault('voices', {})[str(step)] = name
    except Exception as error:
        print('no voice of this step:', type(error).__name__, error, file=sys.stderr, flush=True)
        if os.path.exists(out + name + '.part'):
            os.remove(out + name + '.part')
