# Reading swipes

`NeuralGlideTypingClassifier` reads a swipe in two steps:

1. `GlideNet`, a small convolutional network (281,000 weights, 560 KB), says for every quarter of a key of
   the swipe how likely each key is to be pressed there. It is told where the keys are, never which letters
   are on them, so one network serves every language of a script. It does have to know layouts like the one it
   is used on: trained on Russian ones alone it reads English swipes worse than the old classifier (70.9 % of
   3000, against 77.6 %), which is why the network is chosen by script and the old way stays for the others.
2. `GlideTree` looks for the words of the language that fit those presses best, weighed by how common they are.

## What it is worth

6000 real Russian swipes that neither the training nor any setting has seen, е and ё counted as one letter.
The code measured is the code of the app; the time is that of one core of an Apple laptop.

| | first word right | among the first 3 | among the first 8 | time |
|---|---|---|---|---|
| `StatisticalGlideTypingClassifier`, bundled Russian list | 64.8 % | 71.4 % | 73.8 % | |
| `NeuralGlideTypingClassifier` | 85.2 % | 90.9 % | 92.7 % | 3 ms |

## Files

- `words.py` makes `<lang>.words`. Languages without one use their typing dictionary.
- `export.py` turns a trained network into `<script>.bin`.

The swipes are those of the NeuroSwipe contest (Yandex Cup 2023). They are public but came without a license.
`cyrillic.bin` and `ru.words`, which are made from them, are therefore not in this repository for now; without them
swipes are read the old way and the tests that need them are skipped.
