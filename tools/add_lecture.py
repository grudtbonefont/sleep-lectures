#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Добавление лекции в репозиторий «Лекции во сне».

Пример:
    python3 tools/add_lecture.py --subject "Информационные системы" \
        --title "Что такое информационная система" --text my_lecture.txt

Скрипт:
  1. делит текст на сегменты (заголовки тем и предложения);
  2. озвучивает каждый сегмент голосом edge-tts (ru-RU-DmitryNeural);
  3. склеивает сегменты, вставляя паузы (константы ниже);
  4. сохраняет lectures/<предмет>/<id>/audio.mp3, text.txt, timings.json;
  5. обновляет lectures/index.json.
После этого достаточно сделать git commit + git push, и в приложении нажать «Обновить».
"""
import argparse
import asyncio
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile

import edge_tts

# ---------------------------------------------------------------- настройки
VOICE = "ru-RU-DmitryNeural"   # говорит по-русски
RATE = "-5%"                               # чуть медленнее обычного (для сна)
PITCH = "+0Hz"

PAUSE_AFTER_SENTENCE_MS = 700    # доп. тишина после каждого предложения/определения
PAUSE_AFTER_PARAGRAPH_MS = 1200  # доп. тишина в конце абзаца (вместо паузы предложения)
PAUSE_BEFORE_TOPIC_MS = 2500     # тишина перед каждой новой темой/заголовком
PAUSE_AFTER_TOPIC_MS = 1000      # тишина после произнесённого заголовка
LEAD_IN_MS = 500                 # тишина в самом начале файла
TAIL_MS = 1500                   # тишина в конце (перед повтором следующей лекции)

HEADING_MAX_LEN = 80
SAMPLE_RATE = 24000
MP3_BITRATE = "64k"

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LECTURES_DIR = os.path.join(ROOT, "lectures")
INDEX_PATH = os.path.join(LECTURES_DIR, "index.json")

TRANSLIT = {
    "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "е": "e", "ё": "e", "ж": "zh",
    "з": "z", "и": "i", "й": "y", "к": "k", "л": "l", "м": "m", "н": "n", "о": "o",
    "п": "p", "р": "r", "с": "s", "т": "t", "у": "u", "ф": "f", "х": "h", "ц": "c",
    "ч": "ch", "ш": "sh", "щ": "sch", "ъ": "", "ы": "y", "ь": "", "э": "e", "ю": "yu",
    "я": "ya",
}


def slugify(s):
    s = s.lower()
    out = "".join(TRANSLIT.get(ch, ch) for ch in s)
    out = re.sub(r"[^a-z0-9]+", "-", out).strip("-")
    return out[:60] or "lecture"


# ---------------------------------------------------------------- разбор текста
TERMINAL = tuple(".!?…:;")


def parse_text(raw):
    """Возвращает (display_text, segments). segment = dict(kind, char_start, char_end)."""
    raw = raw.replace("\r\n", "\n").replace("\r", "\n")
    lines = raw.split("\n")
    out_lines = []      # итоговые строки текста для показа
    kinds = []          # 'heading' | 'text' | 'blank'
    for i, line in enumerate(lines):
        st = line.strip()
        if not st:
            out_lines.append("")
            kinds.append("blank")
            continue
        bullet = re.match(r"^[-*•–—]\s+", st)
        if bullet and not st.startswith("#"):
            st = "• " + st[bullet.end():].strip()
        nxt_blank = (i + 1 >= len(lines)) or (not lines[i + 1].strip())
        is_heading = False
        if st.startswith("#"):
            st = st.lstrip("#").strip()
            is_heading = True
        elif re.match(r"^тема\b", st, re.IGNORECASE):
            is_heading = True
        elif len(st) < HEADING_MAX_LEN and not st.endswith(TERMINAL) and nxt_blank:
            is_heading = True
        out_lines.append(st)
        kinds.append("heading" if is_heading else "text")

    # склеиваем текст, запоминая смещения строк
    # схлопываем повторяющиеся пустые строки
    text_parts = []
    line_info = []  # (kind, start, end)
    pos = 0
    prev_blank = True
    prev_list = False
    for st, kind in zip(out_lines, kinds):
        if kind == "blank":
            if prev_blank:
                continue
            text_parts.append("\n")
            pos += 1
            prev_blank = True
            continue
        is_list = kind == "text" and bool(re.match(r"^(•\s|\d{1,3}[.)]\s)", st))
        # каждый пункт списка — отдельный абзац
        if (is_list or prev_list) and not prev_blank:
            text_parts.append("\n")
            pos += 1
        text_parts.append(st + "\n")
        line_info.append((kind, pos, pos + len(st)))
        pos += len(st) + 1
        prev_blank = False
        prev_list = is_list
    text = "".join(text_parts).rstrip("\n") + "\n"

    segments = []
    for li, (kind, s, e) in enumerate(line_info):
        if kind == "heading":
            segments.append({"kind": "heading", "char_start": s, "char_end": e})
            continue
        # абзац заканчивается, если следующая строка — пустая или заголовок
        line = text[s:e]
        bounds = []
        for m in re.finditer(r"[^.!?…]+(?:[.!?…]+[»\")]*|$)", line):
            seg = m.group(0)
            if not seg.strip():
                continue
            lead = len(seg) - len(seg.lstrip())
            trail = len(seg) - len(seg.rstrip())
            bounds.append([s + m.start() + lead, s + m.end() - trail])
        # «1. Агенты…» — номер пункта не отделяем от текста пункта
        merged = []
        for b in bounds:
            if merged and re.fullmatch(r"(•\s*)?\d{1,3}[.)]", text[merged[-1][0]:merged[-1][1]]):
                merged[-1][1] = b[1]
            else:
                merged.append(b)
        for a_, b_ in merged:
            segments.append({"kind": "sentence", "char_start": a_, "char_end": b_})
        if segments and segments[-1]["kind"] == "sentence":
            end_of_par = (li + 1 >= len(line_info)) or ("\n\n" in text[e:line_info[li + 1][1]]) \
                or line_info[li + 1][0] == "heading"
            if end_of_par:
                segments[-1]["par_end"] = True
    return text, segments


# ---------------------------------------------------------------- синтез
async def synth(seg_text, mp3_path):
    comm = edge_tts.Communicate(seg_text, VOICE, rate=RATE, pitch=PITCH, boundary="WordBoundary")
    words = []
    with open(mp3_path, "wb") as f:
        async for chunk in comm.stream():
            if chunk["type"] == "audio":
                f.write(chunk["data"])
            elif chunk["type"] == "WordBoundary":
                words.append((chunk["offset"] / 10000.0, chunk["duration"] / 10000.0, chunk["text"]))
    return words


def decode_pcm(mp3_path):
    res = subprocess.run(["ffmpeg", "-v", "error", "-i", mp3_path, "-f", "s16le", "-ac", "1",
                          "-ar", str(SAMPLE_RATE), "-"], capture_output=True, check=True)
    return res.stdout


def silence(ms):
    return b"\x00\x00" * int(SAMPLE_RATE * ms / 1000)


# Замены только для озвучки: символ в тексте -> как произнести. Позиции слов пересчитываются на исходный текст.
SPEECH_REPLACEMENTS = [
    (re.compile(r"&"), "и"),          # «Backup & Replication» -> «Backup и Replication»
    (re.compile(r"•"), ""),           # маркер списка не читается
    # Аббревиатуры: Дмитрий читает их как слова («субд», «ип»…) — произносим по буквам
    (re.compile(r"(?<![А-Яа-яЁё\w])СУБД(?![А-Яа-яЁё\w])"), "эс у бэ дэ"),
    (re.compile(r"(?<![А-Яа-яЁё\w])БД(?![А-Яа-яЁё\w])"), "бэ дэ"),
    (re.compile(r"(?<![А-Яа-яЁё\w])ИС(?![А-Яа-яЁё\w])"), "и эс"),
    (re.compile(r"(?<![А-Яа-яЁё\w])ОС(?![А-Яа-яЁё\w])"), "о эс"),
    (re.compile(r"(?<![А-Яа-яЁё\w])ИБП(?![А-Яа-яЁё\w])"), "и бэ пэ"),
    (re.compile(r"(?<=\w)/(?=\w)"), " "),   # «Backup/Restore», «и/или» — слэш не читается
    (re.compile(r"(?<=\w)_(?=\w)"), " "),   # «BODY_LOG» -> «BODY LOG»
    (re.compile(r"(?<!\w)/(?=\w)"), ""),    # «/etc» -> «etc» (слэш в начале пути не читается)
    (re.compile(r"\\"), " "),              # «C:\ProgramData» -> «C ProgramData»
    (re.compile(r"(?<=[A-Za-z]):(?=\\)"), ""),  # «C: ProgramData» -> «C ProgramData»
    (re.compile(r"(?<!\w)5xx(?!\w)"), "пятьсот икс"),  # «ошибки 5xx»
]


def speech_form(seg_text):
    """Текст для озвучки и список замен (s_start, s_end, d_start, d_end) в координатах обоих текстов."""
    spans = []
    for rx, rep in SPEECH_REPLACEMENTS:
        for m in rx.finditer(seg_text):
            spans.append((m.start(), m.end(), rep))
    spans.sort()
    out, maps, pos, slen = [], [], 0, 0
    for a_, b_, rep in spans:
        chunk = seg_text[pos:a_]
        out.append(chunk)
        slen += len(chunk)
        out.append(rep)
        maps.append((slen, slen + len(rep), a_, b_))
        slen += len(rep)
        pos = b_
    out.append(seg_text[pos:])
    return "".join(out), maps


def to_display(i, maps, is_end=False):
    """Позиция i из текста озвучки -> позиция в исходном тексте сегмента."""
    delta = 0
    for ss, se, a_, b_ in maps:
        if i < ss or (i == ss and is_end):
            break
        if i < se or (i == se and is_end and se > ss):
            return b_ if is_end else a_
        delta += (b_ - a_) - (se - ss)
    return i + delta


def map_words(seg_text, base_char, words):
    """Находит каждое слово из WordBoundary в тексте сегмента."""
    out = []
    cur = 0
    low = seg_text.lower()
    for off, dur, w in words:
        w = w.strip()
        if not w:
            continue
        idx = seg_text.find(w, cur)
        if idx < 0:
            idx = low.find(w.lower(), cur)
        if idx < 0 or idx - cur > 40:
            # не нашли — ищем первое слово (буквы/цифры) после курсора
            m = re.search(r"\w+", seg_text[cur:])
            if not m:
                continue
            idx, ln = cur + m.start(), len(m.group(0))
        else:
            ln = len(w)
        out.append([off, off + dur, base_char + idx, base_char + idx + ln])
        cur = idx + ln
    return out


async def build(text, segments, workdir):
    pcm = bytearray(silence(LEAD_IN_MS))
    words_out, segs_out = [], []
    total = len(segments)
    for i, seg in enumerate(segments):
        seg_text = text[seg["char_start"]:seg["char_end"]]
        spoken, smaps = speech_form(seg_text)
        if seg["kind"] == "heading" and i > 0:
            pcm += silence(PAUSE_BEFORE_TOPIC_MS)
        offset_ms = len(pcm) / 2 / SAMPLE_RATE * 1000.0
        mp3 = os.path.join(workdir, "seg%04d.mp3" % i)
        for attempt in range(10):
            try:
                words = await synth(spoken, mp3)
                break
            except Exception as e:  # сетевые ошибки
                if attempt == 9:
                    raise
                print("  повтор из-за ошибки:", e, file=sys.stderr)
                await asyncio.sleep(min(60, 5 * (attempt + 1)))
        audio = decode_pcm(mp3)
        pcm += audio
        seg_dur = len(audio) / 2 / SAMPLE_RATE * 1000.0
        for w in map_words(spoken, 0, words):
            ds = seg["char_start"] + to_display(w[2], smaps)
            de = seg["char_start"] + to_display(w[3], smaps, True)
            while ds < de and text[ds].isspace():
                ds += 1
            while de > ds and text[de - 1].isspace():
                de -= 1
            if de <= ds:
                continue
            words_out.append({"start_ms": int(round(offset_ms + w[0])),
                              "end_ms": int(round(offset_ms + w[1])),
                              "char_start": ds, "char_end": de})
        segs_out.append({"kind": seg["kind"], "start_ms": int(round(offset_ms)),
                         "end_ms": int(round(offset_ms + seg_dur)),
                         "char_start": seg["char_start"], "char_end": seg["char_end"]})
        if seg["kind"] == "heading":
            pcm += silence(PAUSE_AFTER_TOPIC_MS)
        elif seg.get("par_end"):
            pcm += silence(PAUSE_AFTER_PARAGRAPH_MS)
        else:
            pcm += silence(PAUSE_AFTER_SENTENCE_MS)
        print("  [%d/%d] %s" % (i + 1, total, seg_text[:60]))
    pcm += silence(TAIL_MS)
    return bytes(pcm), words_out, segs_out


def encode_mp3(pcm, out_path, workdir):
    raw = os.path.join(workdir, "all.pcm")
    with open(raw, "wb") as f:
        f.write(pcm)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "s16le", "-ar", str(SAMPLE_RATE), "-ac", "1",
                    "-i", raw, "-c:a", "libmp3lame", "-b:a", MP3_BITRATE, out_path], check=True)


# ---------------------------------------------------------------- index.json
def load_index():
    if os.path.exists(INDEX_PATH):
        with open(INDEX_PATH, encoding="utf-8") as f:
            return json.load(f)
    return {"version": 1, "updated": "", "subjects": [], "lectures": []}


def save_index(idx):
    idx["updated"] = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    subjects = {}
    for s in idx.get("subjects", []):
        subjects[s["id"]] = s
    for lec in idx["lectures"]:
        if lec["subject_id"] not in subjects:
            subjects[lec["subject_id"]] = {"id": lec["subject_id"], "name": lec["subject"]}
    used = {l["subject_id"] for l in idx["lectures"]}
    idx["subjects"] = sorted([s for s in subjects.values() if s["id"] in used], key=lambda s: s["name"])
    idx["lectures"].sort(key=lambda l: (l["subject"], l["title"]))
    with open(INDEX_PATH, "w", encoding="utf-8") as f:
        json.dump(idx, f, ensure_ascii=False, indent=2)
        f.write("\n")


def sha1_files(paths):
    h = hashlib.sha1()
    for p in paths:
        with open(p, "rb") as f:
            h.update(f.read())
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser(description="Озвучить лекцию и добавить её в lectures/")
    ap.add_argument("--subject", required=True, help="Предмет (папка в приложении)")
    ap.add_argument("--title", required=True, help="Название лекции")
    ap.add_argument("--text", required=True, help="Путь к .txt с текстом лекции (UTF-8)")
    ap.add_argument("--id", help="ID лекции (по умолчанию — транслит названия)")
    args = ap.parse_args()

    with open(args.text, encoding="utf-8-sig") as f:
        raw = f.read()
    text, segments = parse_text(raw)
    if not segments:
        sys.exit("Текст пустой")

    subject_id = slugify(args.subject)
    lecture_id = args.id or slugify(args.title)
    rel_dir = "%s/%s" % (subject_id, lecture_id)
    out_dir = os.path.join(LECTURES_DIR, subject_id, lecture_id)
    os.makedirs(out_dir, exist_ok=True)
    print("Сегментов: %d. Озвучиваю голосом %s..." % (len(segments), VOICE))

    with tempfile.TemporaryDirectory() as tmp:
        pcm, words, segs = asyncio.run(build(text, segments, tmp))
        duration_ms = int(round(len(pcm) / 2 / SAMPLE_RATE * 1000))
        encode_mp3(pcm, os.path.join(out_dir, "audio.mp3"), tmp)

    with open(os.path.join(out_dir, "text.txt"), "w", encoding="utf-8") as f:
        f.write(text)
    timings = {"version": 1, "duration_ms": duration_ms, "voice": VOICE,
               "words": words, "segments": segs}
    with open(os.path.join(out_dir, "timings.json"), "w", encoding="utf-8") as f:
        json.dump(timings, f, ensure_ascii=False, separators=(",", ":"))

    files = {k: rel_dir + "/" + v for k, v in
             (("audio", "audio.mp3"), ("text", "text.txt"), ("timings", "timings.json"))}
    full = [os.path.join(LECTURES_DIR, p) for p in files.values()]
    entry = {
        "id": lecture_id,
        "title": args.title,
        "subject": args.subject,
        "subject_id": subject_id,
        "duration_ms": duration_ms,
        "audio": files["audio"],
        "text": files["text"],
        "timings": files["timings"],
        "size_bytes": sum(os.path.getsize(p) for p in full),
        "hash": sha1_files(full),
        "updated": dt.date.today().isoformat(),
    }
    idx = load_index()
    idx["lectures"] = [l for l in idx["lectures"]
                       if not (l["id"] == lecture_id and l["subject_id"] == subject_id)]
    idx["lectures"].append(entry)
    save_index(idx)
    print("Готово: lectures/%s (%.1f c). Теперь: git add lectures && git commit -m \"Лекция\" && git push"
          % (rel_dir, duration_ms / 1000.0))


if __name__ == "__main__":
    main()
