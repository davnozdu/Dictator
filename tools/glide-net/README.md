# Reading swipes

`NeuralGlideTypingClassifier` reads a swipe in two steps:

1. `GlideNet`, a small convolutional network (615,000 weights, 1.2 MB), says for every quarter of a key of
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
| `NeuralGlideTypingClassifier`, 281,000 weights | 85.2 % | 90.9 % | 92.7 % | 3 ms |
| `NeuralGlideTypingClassifier`, 615,000 weights (`cyrillic.bin`) | 86.3 % | 91.8 % | 93.3 % | 5 ms |

## Files

- `prepare.py` downloads the swipes and cuts them into frames, `train.py` trains the network (both on a GPU machine).
  `cyrillic.bin` is `train.py 12000 8192 192`, 42 minutes on an A100.
- `export.py` turns a trained network into `<script>.bin`.
- `words.py` makes `<lang>.words`. Languages without one use their typing dictionary.

`cyrillic.bin` and `ru.words` are made from the swipes of the NeuroSwipe contest (Yandex Cup 2023). Those are public
but came without a licence. The swipes themselves are not in this repository. Without the two files swipes are read
the old way and the tests that need them are skipped.
