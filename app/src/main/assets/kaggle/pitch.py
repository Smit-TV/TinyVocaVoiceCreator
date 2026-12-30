"""The pitch of a recording, for both training scripts."""
import numpy as np


def pitch(sound, rate=24000, hop=256, low=50., high=600., silence=.03, voicing=.4, octave=.01, jump=.35, change=.14, best=12):
    """Pitch and voicing of each frame, by Boersma's autocorrelation method (1993, the one of Praat). Unlike librosa.pyin it keeps deep and creaky voices, and takes far less time."""
    size = int(3 * rate / low) // 2 * 2
    fft = 1 << int(np.ceil(np.log2(size * 1.5)))
    frames = int(np.ceil(len(sound) / hop))
    padded = np.pad(np.asarray(sound, np.float64), (size // 2, size // 2 + hop))
    cut = np.lib.stride_tricks.sliding_window_view(padded, size)[::hop][:frames]
    cut = cut - cut.mean(1, keepdims=True)
    peak = np.abs(cut[:, size // 2 - int(rate / low) // 2:size // 2 + int(rate / low) // 2]).max(1) / max(np.abs(sound).max(), 1e-9)
    window = np.hanning(size)
    own = np.fft.irfft(np.abs(np.fft.rfft(window, fft)) ** 2)
    first, last = int(rate / high), int(rate / low) + 2
    both = np.fft.irfft(np.abs(np.fft.rfft(cut * window, fft, axis=1)) ** 2, axis=1)[:, :last + 1]
    likeness = both / np.maximum(both[:, :1], 1e-12) / (own[:last + 1] / own[0])
    middle, left, right = likeness[:, first:last], likeness[:, first - 1:last - 1], likeness[:, first + 1:last + 1]
    bend = left - 2 * middle + right
    shift = np.where(bend < 0, .5 * (left - right) / np.where(bend < 0, bend, -1), 0).clip(-.5, .5)
    top = middle - .25 * (left - right) * shift
    top = np.where(top > 1, 1 / np.maximum(top, 1e-9), top)
    lag = np.arange(first, last) + shift
    score = np.where((middle > left) & (middle >= right) & (top > .15), top - octave * np.log2(low * lag / rate), -9.)
    pick = np.argpartition(-score, best, axis=1)[:, :best]
    score, tone = np.take_along_axis(score, pick, 1), np.log2(rate / np.take_along_axis(lag, pick, 1))
    # The way through the frames: the last state is "no voice"
    score = np.concatenate((score, (voicing + np.maximum(0, 2 - peak / silence * (1 + voicing)))[:, None]), 1)
    scale = .01 * rate / hop
    back, total = np.zeros((frames, best + 1), int), score[0]
    for t in range(1, frames):
        cost = np.full((best + 1, best + 1), change * scale)
        cost[:best, :best] = jump * scale * np.abs(tone[t - 1][:, None] - tone[t][None])
        cost[best, best] = 0
        way = total[:, None] - cost
        back[t] = way.argmax(0)
        total = way.max(0) + score[t]
    state = int(total.argmax())
    f0, voiced = np.full(frames, np.nan), np.zeros(frames, bool)
    for t in range(frames - 1, -1, -1):
        if state < best:
            f0[t], voiced[t] = 2 ** tone[t, state], True
        state = back[t, state]
    return f0, voiced


def instead():
    """The trainers' own preparation asks librosa.pyin; from now on this answers."""
    import librosa

    def pyin(y, fmin, fmax, sr, hop_length, **rest):
        return *pitch(y, sr, hop_length, float(fmin), float(fmax)), None

    librosa.pyin = pyin
