# Which word comes next

`WordContext` says how much likelier a word becomes by the four words before it. It is asked about words somebody else
has found: the readings of a swipe, the words a typing slip may have been, the words that begin with what is typed,
and the 8000 commonest words when the next one is to be offered (`ContextRanking`). Languages without a network keep
the tables of word pairs.

A word is the sum of its pieces: the whole word, its last one to four letters, and its beginning, each hashed into one
of 40,000 rows of 64 numbers. So the network needs no list of words, knows what goes with an ending it has never seen
on that word, and has an opinion on names. Two small layers turn the four words before into what is expected, the
middle one 384 wide: against 128 it gave a point more for the next word and about half a point elsewhere, for 0.3 MB.
5.6 MB, 4.0 MB of it in the APK; 0.1 ms for a swipe and 0.1 to 1.6 ms for a keystroke on one core of a laptop.

## What it is worth in Russian

Real sentences that the network was not trained on, the dictionary and the decoders of the app. The word meant is the
first one offered / among the first three:

| letters typed | Tatoeba, tables of pairs | Tatoeba, network | subtitles, tables of pairs | subtitles, network |
|---|---|---|---|---|
| none, the next word | 7.5 / 14.0 % | 15.6 / 24.9 % | 8.0 / 14.3 % | 16.2 / 26.3 % |
| 1 | 22.3 / 34.8 % | 34.3 / 49.3 % | 23.0 / 37.3 % | 35.4 / 52.1 % |
| 2 | 29.8 / 43.2 % | 46.0 / 64.0 % | 33.1 / 47.2 % | 50.6 / 69.1 % |
| 3 | 36.1 / 54.7 % | 63.4 / 81.3 % | 39.7 / 57.3 % | 64.3 / 81.6 % |
| 4 | 45.6 / 66.4 % | 73.3 / 88.1 % | 45.3 / 66.7 % | 71.9 / 89.6 % |

At the beginning of a sentence there are no words to go by, only that it begins: after three letters 40.4 / 64.2 % with the
tables and 47.3 / 73.4 % with the network (Tatoeba). After one letter there the tables still offer the word among three a
little more often, 43.3 against 39.5 %.

A finger one key beside the right one, read as the word meant: 97.9 to 98.4 % with the tables, 99.1 to 99.3 % with the network.
What it does for swipes is in `tools/glide-net/README.md`.

The swipes of the table there had no part in choosing anything. For typing, the two weights in `ContextRanking` were
taken from a coarse grid over these same sentences, where all but the extremes came within a point of each other.

## What it is worth in Czech and English

The same check on the subtitles of each language that the network was not trained on, with the app's dictionary.
"Tables" are the word pairs and triples that these languages had before:

| letters typed | Czech, tables | Czech, network | English, tables | English, network |
|---|---|---|---|---|
| none, the next word | 7.6 / 15.8 % | 18.8 / 30.3 % | 10.8 / 19.4 % | 14.5 / 23.7 % |
| 1 | 26.3 / 37.1 % | 38.8 / 54.8 % | 30.4 / 47.5 % | 39.4 / 58.0 % |
| 2 | 25.3 / 45.2 % | 45.4 / 67.2 % | 37.7 / 57.7 % | 51.5 / 71.8 % |
| 3 | 40.9 / 61.3 % | 63.5 / 81.8 % | 50.3 / 74.1 % | 69.0 / 86.0 % |
| 4 | 43.6 / 72.2 % | 67.8 / 87.1 % | 59.2 / 85.8 % | 77.3 / 92.8 % |

A finger one key beside the right one: Czech 96.2 % with the tables, 98.8 % with the network; English 95.4 and 98.3 %.
Up to 1.5 ms a keystroke on one core of a laptop.

Czech and English are swiped with the outline reader (`StatisticalGlideTypingClassifier`), and it asks the network too:
its 20 best words are ranked again, the network's say weighted 0.08 against the logarithm of the outline's misfit.
5557 English swipes of the FUTO set, each put after a sentence from the subtitles that ends before that word, one
third of them to choose the weight: the word meant first / among three / among eight went from 81.1 / 91.7 / 94.5 %
to 85.9 / 93.5 / 94.8 %, at no cost in time. Every weight from 0.05 to 0.12 came within half a point of the best. There
are no Czech swipes to check against; Czech has the same weight.

## Files

- `ids.cpp` turns text into the numbers of its words. Build with `c++ -O2`.
- `train.py` trains on them and writes `<lang>.next`.
- `Near.kt` lists for it the words that look alike as swipes. Optional, worth 0.1 to 0.2 points for swipes.

```
ids ru.words text.ids < subtitles.txt
python3 train.py ru.words text.ids 24000 ru.next near.txt     # 35 minutes on an M2 Pro
ids cs.words cs.ids latin < subtitles.txt                      # Latin letters, accents, ' and - inside a word
python3 train.py cs.words cs.ids 16000 cs.next                # 15 minutes
```

`ru.next` is trained on the Russian half of OpenSubtitles 2018 as published by OPUS (http://www.opensubtitles.org;
P. Lison and J. Tiedemann, 2016), 138 million words of it. No text can be read back out of it, only how pieces of
words go together. Tatoeba (CC BY 2.0) was used for the checks alone. `cs.next` and `en.next` come from the Czech and
English halves of the same collection, 168 million words each, taken in a random sample of blocks of a million.
