# Which word comes next

`WordContext` says how much likelier a word becomes by the four words before it. It is asked about words somebody else
has found: the readings of a swipe, the words a typing slip may have been, the words that begin with what is typed,
and the 8000 commonest words when the next one is to be offered (`ContextRanking`). Languages without a network keep
the tables of word pairs.

A word is the sum of its pieces: the whole word, its last one to four letters, and its beginning, each hashed into one
of 40,000 rows of 64 numbers. So the network needs no list of words, knows what goes with an ending it has never seen
on that word, and has an opinion on names. Two small layers turn the four words before into what is expected.
5.3 MB, 3.8 MB of it in the APK; 0.1 ms for a swipe and 0.1 to 1.2 ms for a keystroke on one core of a laptop.

## What it is worth in Russian

Real sentences that the network was not trained on, the dictionary and the decoders of the app. The word meant is the
first one offered / among the first three:

| letters typed | Tatoeba, tables of pairs | Tatoeba, network | subtitles, tables of pairs | subtitles, network |
|---|---|---|---|---|
| none, the next word | 7.5 / 14.0 % | 14.3 / 23.8 % | 9.4 / 15.2 % | 16.9 / 26.7 % |
| 1 | 22.3 / 34.8 % | 33.6 / 49.0 % | 23.1 / 36.3 % | 34.4 / 52.3 % |
| 2 | 29.8 / 43.2 % | 45.7 / 65.0 % | 33.3 / 47.3 % | 51.5 / 69.5 % |
| 3 | 36.1 / 54.6 % | 62.1 / 80.3 % | 38.8 / 57.0 % | 63.6 / 80.9 % |
| 4 | 45.5 / 66.3 % | 72.5 / 88.3 % | 44.6 / 67.3 % | 70.3 / 87.4 % |

At the beginning of a sentence there are no words to go by, only that it begins: after three letters 49.8 / 70.0 % with the
tables and 53.8 / 74.6 % with the network.

A finger one key beside the right one, read as the word meant: 97.8 to 97.9 % with the tables, 98.7 to 99.1 % with the network.
What it does for swipes is in `tools/glide-net/README.md`.

The swipes of the table there had no part in choosing anything. For typing, the two weights in `ContextRanking` were
taken from a coarse grid over these same sentences, where all but the extremes came within a point of each other.

## Files

- `ids.cpp` turns text into the numbers of its words. Build with `c++ -O2`.
- `train.py` trains on them and writes `<lang>.next`.
- `Near.kt` lists for it the words that look alike as swipes. Optional, worth 0.1 to 0.2 points for swipes.

```
ids ru.words text.ids < subtitles.txt
python3 train.py ru.words text.ids 24000 ru.next near.txt     # 35 minutes on an M2 Pro
```

`ru.next` is trained on the Russian half of OpenSubtitles 2018 as published by OPUS (http://www.opensubtitles.org;
P. Lison and J. Tiedemann, 2016), 138 million words of it. No text can be read back out of it, only how pieces of
words go together. Tatoeba (CC BY 2.0) was used for the checks alone.
