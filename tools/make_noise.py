# Генерация бесшовных фоновых шумов (периодический шум через FFT => конец совпадает с началом).
import numpy as np, wave, os
SR = 22050
N = SR * 20
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res", "raw")
rng = np.random.default_rng(42)

def shaped(gain):
    spec = rng.normal(size=N // 2 + 1) + 1j * rng.normal(size=N // 2 + 1)
    f = np.fft.rfftfreq(N, 1 / SR)
    spec *= gain(np.maximum(f, 1.0))
    spec[0] = 0
    return np.fft.irfft(spec, n=N)

def norm(x, peak=0.5):
    return x / np.max(np.abs(x)) * peak

def save(name, x):
    pcm = (np.clip(x, -1, 1) * 32767).astype("<i2")
    with wave.open(os.path.join(OUT, name + ".wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm.tobytes())

# белый (слегка смягчённый сверху)
save("noise_white", norm(shaped(lambda f: 1.0 / (1 + (f / 9000) ** 2)), 0.35))
# коричневый 1/f^2 (ниже 20 Гц срезаем)
save("noise_brown", norm(shaped(lambda f: 1.0 / f * (f > 20)), 0.6))
# дождь: розовый шум с полосой 400-6000 Гц + капли
base = shaped(lambda f: (1 / np.sqrt(f)) * np.exp(-((np.log(f / 1800)) ** 2) / 1.2) * (f > 150))
base = norm(base, 0.3)
# медленная «волна» интенсивности, периодичная на всём файле
t = np.arange(N) / N
base *= 0.85 + 0.15 * np.sin(2 * np.pi * 3 * t) * np.sin(2 * np.pi * 7 * t + 1)
drops = np.zeros(N)
for _ in range(2600):
    pos = rng.integers(0, N)
    ln = rng.integers(60, 400)
    amp = rng.uniform(0.02, 0.15)
    env = np.exp(-np.arange(ln) / (ln / 5)) * rng.normal(size=ln)
    idx = (pos + np.arange(ln)) % N
    drops[idx] += env * amp
# сглаживаем капли высокочастотным фильтром в частотной области (периодично)
D = np.fft.rfft(drops); f = np.fft.rfftfreq(N, 1 / SR)
D *= (f > 1200) * np.exp(-f / 9000)
drops = np.fft.irfft(D, n=N)
save("noise_rain", norm(base + norm(drops, 0.25), 0.55))
print("ok")
