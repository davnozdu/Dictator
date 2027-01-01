# Reading swipes

`NeuralGlideTypingClassifier` reads a swipe in two steps:

1. `GlideNet`, a small convolutional network (615,000 weights, 1.2 MB), says for every quarter of a key of
   the swipe how likely each key is to be pressed there. It is told where the keys are, never which letters
   are on them, so one network serves every language of a script. It does have to know layouts like the one it
   is used on: trained on Russian ones alone it reads English swipes worse than the old classifier (70.9 % of
   3000, against 77.6 %), which is why the network is chosen by script and the old way stays for the others.
2. `GlideTree` looks for the words of the language that fit those presses best, weighed by how common they are.
3. `WordContext` (`tools/word-context`) puts those words in order by what stands before the cursor: "ерундой" and
   "ерунда" are all but the same swipe, and only "всякой" tells which one is meant.

A finger often leaves a long word before its end, once it is plain which word it is: of the long words that were
not found at all, half ended more than a key and a half short of their last letter. So a reading that has gone
through five keys or more also stands for the three likeliest words it could still become, each key not reached
costing 2.5 nats.

## What it is worth

6000 real Russian swipes that neither the training nor any setting has seen, е and ё counted as one letter.
The code measured is the code of the app; the time is that of one core of an Apple laptop.

| | first word right | among the first 3 | among the first 8 | time |
|---|---|---|---|---|
| `StatisticalGlideTypingClassifier`, bundled Russian list | 64.8 % | 71.4 % | 73.8 % | |
| `NeuralGlideTypingClassifier`, 281,000 weights | 85.2 % | 90.9 % | 92.7 % | 3 ms |
| `NeuralGlideTypingClassifier`, 615,000 weights (`cyrillic.bin`) | 86.3 % | 91.8 % | 93.3 % | 5 ms |

With the words before the cursor, which the swipes above came without: each swipe was given the beginnings of up to
three real sentences its word is found in. A word nobody uses in a sentence is not counted, hence the higher shares.

| sentences from | without context: first, among 3, among 8 | with context |
|---|---|---|
| Tatoeba | 88.6 / 93.7 / 95.0 % | 91.5 / 95.0 / 95.9 % |
| film subtitles not trained on | 88.9 / 93.9 / 95.3 % | 91.7 / 95.3 / 96.1 % |

Finishing the words left before their end, on the half of these swipes that had no part in choosing how: subtitles
91.9 / 95.4 / 96.0 % became 92.1 / 95.7 / 96.6 %, Tatoeba 91.7 / 95.0 / 95.8 % became 91.8 / 95.4 / 96.5 %. Words of
nine letters or more that were not offered at all went from 18 to 14 % with the subtitles, from 20 to 16 % with
Tatoeba.

## Files

- `prepare.py` downloads the swipes and cuts them into frames, `train.py` trains the network (both on a GPU machine).
  `cyrillic.bin` is `train.py 12000 8192 192`, 42 minutes on an A100.
- `export.py` turns a trained network into `<script>.bin`.
- `words.py` makes `<lang>.words`. Languages without one use their typing dictionary.

`cyrillic.bin` and `ru.words` are made from the swipes of the NeuroSwipe contest (Yandex Cup 2023). Those are public
but came without a licence. The swipes themselves are not in this repository. Without the two files swipes are read
the old way and the tests that need them are skipped.
