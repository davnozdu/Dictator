# Reading swipes

`NeuralGlideTypingClassifier` reads a swipe in two steps:

1. `GlideNet`, a small convolutional network (281,000 weights, 560 KB), says for every quarter of a key of
   the swipe how likely each key is to be pressed there. It is told where the keys are, never which letters
   are on them, so one network serves every layout and language.
2. `GlideTree` looks for the words of the language that fit those presses best, weighed by how common they are.

## What it is worth

6000 real Russian swipes that neither the training nor any setting has seen, е and ё counted as one letter.
The code measured is the code of the app; the time is that of one core of an Apple laptop.

| | first word right | among the first 3 | among the first 8 | time |
|---|---|---|---|---|
| `StatisticalGlideTypingClassifier`, bundled Russian list | 64.8 % | 71.4 % | 73.8 % | |
| `NeuralGlideTypingClassifier`, trained for 2500 of 13000 steps | 83.5 % | 90.1 % | 92.2 % | 3 ms |

## Files

- `words.py` makes `<lang>.words`. Languages without one use their typing dictionary.
- `export.py` turns a trained network into `net.bin`.

The swipes are those of the NeuroSwipe contest (Yandex Cup 2023). They are public but came without a license.
`net.bin` and `ru.words`, which are made from them, are therefore not in this repository for now; without them
swiping finds nothing and the tests that need them are skipped.
