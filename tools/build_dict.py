#!/usr/bin/env python3
"""Build the FlyInput binary dictionary assets. See README.md for inputs.

Binary layouts (big-endian, DataInputStream compatible):
  dict.bin : "FID3" | int count | int singleCount | int dataSize | data | int[count] offsets
             | full index | initials index | T9 index
    data: entries (singles first). int freq | byte nChar | UTF8 word (3*nChar) | byte nVar
          | nVar * (byte n | ASCII spelling (n) | ASCII initials (nChar))
    index: int size | int[size] (row << 4 | variant), sorted by key, then descending frequency
           | int prefixCount | prefixCount * (utf prefix | int[96] most frequent row numbers)
  bigram.bin: "FIB1" | int count | count * (utf prev | byte n | n * (utf next | int score))
  en.bin   : "FIE1" | int count | count * utf word
"""
import hashlib
import re
import struct
import tarfile
from collections import defaultdict
from itertools import groupby
from pathlib import Path

import jieba
from pypinyin import Style, pinyin
from pypinyin.constants import PHRASES_DICT, PINYIN_DICT

ROOT = Path(__file__).resolve().parent
OUT = ROOT.parent / 'app/src/main/assets/dict'
SCOWL = ROOT / 'data/scowl_2020.12.07.orig.tar.gz'
SCOWL_SHA256 = '5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc'

CJK = re.compile(r'^[\u3400-\u4dbf\u4e00-\u9fff]+$')
SYL = re.compile(r'^[a-z]+$')
MAX_KEY_LEN = 48
PREFIX_LIMIT = 96
T9 = str.maketrans('abcdefghijklmnopqrstuvwxyz', '22233344455566677778889999')


def s(x):
    b = x.encode('utf-8')
    return struct.pack('>H', len(b)) + b


def i(x):
    return struct.pack('>i', x)


def load_jieba():
    entries = []
    with (Path(jieba.__file__).parent / 'dict.txt').open(encoding='utf-8') as f:
        for line in f:
            parts = line.split()
            if len(parts) < 2:
                continue
            w, fr = parts[0], parts[1]
            if CJK.fullmatch(w):
                entries.append((w, int(fr)))
    return entries


def supplements():
    weights, pronunciations = {}, {}
    for line in (ROOT / 'common-words.txt').read_text(encoding='utf-8').splitlines():
        if not line or line.startswith('#'):
            continue
        weight, *items = line.split()
        for item in items:
            word, _, spellings = item.partition('=')
            if not CJK.fullmatch(word):
                raise ValueError(f'Invalid word: {word}')
            weights[word] = max(int(weight), weights.get(word, 0))
            if spellings:
                options = [v.split("'") for v in spellings.split(',')]
                if any(len(v) != len(word) or not all(map(SYL.fullmatch, v)) for v in options):
                    raise ValueError(f'Invalid readings: {item}')
                pronunciations[word] = options
    return weights, pronunciations


def readings(word):
    # A phrase has a contextual pronunciation. A Cartesian product of all the
    # readings of its characters invents homophones (e.g. 司库 for ciku).
    syllables = pinyin(word, style=Style.NORMAL, heteronym=len(word) == 1)
    if len(word) == 1:
        return [[v] for v in syllables[0] if SYL.fullmatch(v)]
    if len(syllables) != len(word) or not all(SYL.fullmatch(s[0]) for s in syllables):
        return []
    return [[s[0] for s in syllables]]


def build_lexicon(entries):
    weights, pronunciations = supplements()
    vocab = dict(entries)
    for w, freq in weights.items():
        vocab[w] = max(freq, vocab.get(w, 0))
    for w in PHRASES_DICT:
        if CJK.fullmatch(w):
            vocab.setdefault(w, 1)
    for code in PINYIN_DICT:
        if CJK.fullmatch(chr(code)):
            vocab.setdefault(chr(code), 1)
    gb = {bytes((row, col)).decode('gb2312', errors='ignore')
          for row in range(0xb0, 0xf8) for col in range(0xa1, 0xff)} - {''}
    rows = []
    for w, f in sorted(vocab.items(), key=lambda item: (len(item[0]) != 1, -item[1], item[0])):
        variants = pronunciations.get(w) or readings(w)
        joined = [(''.join(v), ''.join(x[0] for x in v)) for v in variants]
        if joined and len(joined[0][0]) <= MAX_KEY_LEN:
            rows.append((f, w, joined))
    missing = (gb | weights.keys()) - {w for _, w, _ in rows}
    if missing:
        raise ValueError(f'Missing required entries: {sorted(missing)}')
    print(f'lexicon entries: {len(rows)}, curated: {len(weights)}', flush=True)
    return rows


def frequent_prefixes(index, rows, depth=1):
    # Only wide ranges need a shortcut. Looking at the alphabetically first 96
    # results would, for instance, miss 微信 at weix and 中国 at zhongg.
    for prefix, group in groupby(index, key=lambda item: item[0][:depth]):
        matches = list(group)
        if len(prefix) < depth or len(matches) <= PREFIX_LIMIT:
            continue
        if matches[-1][0] == prefix:  # exact entries are already frequency sorted
            continue
        best = sorted(matches, key=lambda pair: -rows[pair[1] >> 4][0])[:PREFIX_LIMIT]
        yield prefix, [v >> 4 for _, v in best]
        yield from frequent_prefixes(matches, rows, depth + 1)


def write_lexicon(rows):
    # Pre-sort all three indexes once. No boxed sort keys or T9 strings at IME startup.
    pool = bytearray()
    offsets, full, initials, digits = [], [], [], []
    for idx, (freq, word, variants) in enumerate(rows):
        offsets.append(len(pool))
        if len(variants) > 16:
            raise ValueError(f'Too many variants: {word}')
        pool.extend(i(freq) + bytes([len(word)]) + word.encode() + bytes([len(variants)]))
        for v, (spelling, abbr) in enumerate(variants):
            pool.extend(bytes([len(spelling)]) + (spelling + abbr).encode('ascii'))
            ref = idx << 4 | v
            full.append((spelling, ref))
            if len(abbr) > 1 and abbr != spelling:
                initials.append((abbr, ref))
            digits.append((spelling.translate(T9), ref))
    singles = sum(len(w) == 1 for _, w, _ in rows)
    print(f'single characters: {singles}, phrases: {len(rows) - singles}', flush=True)
    with (OUT / 'dict.bin').open('wb') as f:
        f.write(b'FID3' + i(len(rows)) + i(singles) + i(len(pool)))
        f.write(pool)
        f.write(struct.pack(f'>{len(rows)}i', *offsets))
        for index in (full, initials, digits):
            index.sort(key=lambda pair: (pair[0], -rows[pair[1] >> 4][0]))
            f.write(i(len(index)))
            f.write(struct.pack(f'>{len(index)}i', *(v for _, v in index)))
            prefixes = list(frequent_prefixes(index, rows))
            f.write(i(len(prefixes)))
            for prefix, best in prefixes:
                f.write(s(prefix))
                f.write(struct.pack(f'>{PREFIX_LIMIT}i', *best))


def build_bigrams(entries, vocab):
    # Split known compounds (北京大学 -> 北京 + 大学). Avoid unrelated
    # neighbours introduced by filtering unrelated words out of page titles.
    pairs = defaultdict(dict)
    for word, freq in entries:
        for cut in range(1, len(word)):
            prev, nxt = word[:cut], word[cut:]
            if prev != nxt and prev in vocab and nxt in vocab:
                pairs[prev][nxt] = freq

    # Everyday conversation often spans multiple dictionary words. These
    # pairs outrank compound splits, but not the user's own continuations.
    with (ROOT / 'associations.txt').open(encoding='utf-8') as f:
        for line in f:
            if not line.strip() or line.startswith('#'):
                continue
            prev, *following = line.split()
            for order, nxt in enumerate(following):
                pairs[prev][nxt] = 1_000_000 - order
    ranked = [(prev, sorted(options.items(), key=lambda x: -x[1])[:8])
              for prev, options in pairs.items()]
    print(f'association words: {len(ranked)}', flush=True)
    return ranked


def build_english():
    if hashlib.sha256(SCOWL.read_bytes()).hexdigest() != SCOWL_SHA256:
        raise ValueError('SCOWL archive checksum mismatch')
    ranks = {}
    with tarfile.open(SCOWL) as archive:
        for level in (10, 20):
            for dialect in ('english', 'american'):
                name = f'scowl-2020.12.07/final/{dialect}-words.{level}'
                with archive.extractfile(name) as f:
                    for line in f:
                        word = line.strip().decode('latin-1')
                        if SYL.fullmatch(word):
                            ranks.setdefault(word, level)
    # Prefer short, everyday completions within each spelling-list tier.
    common = ('the and you for this that have with are can not how what when where why '
              'hello help world thanks please good morning today tomorrow').split()
    for rank, word in enumerate(common):
        if word in ranks:
            ranks[word] = rank - len(common)
    words = sorted(ranks, key=lambda w: (ranks[w], len(w), w))
    print(f'English words: {len(words)}', flush=True)
    return words


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    en = build_english()
    entries = load_jieba()
    rows = build_lexicon(entries)
    write_lexicon(rows)
    bigrams = build_bigrams(entries, {w for _, w, _ in rows})
    with (OUT / 'bigram.bin').open('wb') as f:
        f.write(b'FIB1' + i(len(bigrams)))
        for prev, lst in bigrams:
            f.write(s(prev))
            f.write(struct.pack('>B', len(lst)))
            for nxt, c in lst:
                f.write(s(nxt))
                f.write(i(c))
    with (OUT / 'en.bin').open('wb') as f:
        f.write(b'FIE1' + i(len(en)))
        for w in en:
            f.write(s(w))
    for name in ('dict.bin', 'bigram.bin', 'en.bin'):
        print(name, (OUT / name).stat().st_size // 1024, 'KiB', flush=True)


if __name__ == '__main__':
    main()
