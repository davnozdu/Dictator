// ids <lang.words> <out.ids> [latin]   < text, one line of dialogue or one paragraph a line
//
// Writes the text as the numbers of its words in <lang.words> (int32), which is what train.py of this folder reads.
// A word that is not in the list, a digit or anything else the keyboard does not read over is -1; the beginning of
// a sentence is the number of words in the list. Has to cut text the way WordContext.wordsBefore does.
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <unordered_map>
#include <vector>
using namespace std;

typedef unsigned char u8;

static bool latin = false;

// How many bytes the letter at [s] takes, 0 when it is none of the script.
static int letter(const char* s) {
    u8 a = s[0], b = a ? s[1] : 0;
    if (!latin) return a == 0xD0 || a == 0xD1 ? 2 : 0;
    if ((a | 32) >= 'a' && (a | 32) <= 'z') return 1;
    return (a == 0xC3 && b != 0x97 && b != 0xB7) || a == 0xC4 || a == 0xC5 ? 2 : 0;
}

// How many bytes what may stand between two letters of a word takes: a hyphen, in Latin an apostrophe as well.
static int joint(const char* s) {
    if (s[0] == '-' || (latin && s[0] == '\'')) return 1;
    return latin && !strncmp(s, "\xE2\x80\x99", 3) ? 3 : 0;
}

// The letter at [s], which takes one byte or two.
static int letterAt(const char* s) { return (u8)s[0] < 0x80 ? s[0] : ((u8)s[0] & 0x1F) << 6 | ((u8)s[1] & 0x3F); }

static int lower(int c) {
    if ((c >= 'A' && c <= 'Z') || (c >= 0xC0 && c <= 0xDE && c != 0xD7) || (c >= 0x410 && c <= 0x42F)) return c + 32;
    if (c >= 0x400 && c <= 0x40F) return c + 80;
    if ((c >= 0x100 && c <= 0x137) || (c >= 0x14A && c <= 0x177)) return c | 1;
    if ((c >= 0x139 && c <= 0x148) || (c >= 0x179 && c <= 0x17E)) return c + (c & 1);
    return c;
}

// Lower case, е for ё and ' for every apostrophe.
static void fold(string& s) {
    for (size_t p; (p = s.find("\xE2\x80\x99")) != string::npos;) s.replace(p, 3, "'");
    for (size_t i = 0; i < s.size(); i++) {
        int c = lower(letterAt(&s[i]));
        if (c == 0x451) c = 0x435;
        if (c < 0x80) {
            s[i] = c;
        } else {
            s[i++] = 0xC0 | c >> 6;
            s[i] = 0x80 | (c & 0x3F);
        }
    }
}

int main(int argc, char** argv) {
    if (argc < 3) return 1;
    latin = argc > 3;
    FILE* list = fopen(argv[1], "rb");
    int n;
    if (!list || fread(&n, 4, 1, list) != 1) return 1;
    fseek(list, 4 + n, SEEK_SET);  // how common each word is, one byte each
    string text;
    static char buffer[1 << 20];
    for (size_t r; (r = fread(buffer, 1, sizeof buffer, list));) text.append(buffer, r);
    unordered_map<string, int> id;
    id.reserve(n * 2);
    for (size_t i = 0, p = 0; i < (size_t)n; i++) {
        size_t e = text.find('\n', p);
        string w = text.substr(p, e - p);
        fold(w);
        id.emplace(w, i);
        p = e + 1;
    }

    FILE* out = fopen(argv[2], "wb");
    auto put = [&](int x) { fwrite(&x, 4, 1, out); };
    const int start = n, unknown = -1;
    string w;
    while (fgets(buffer, sizeof buffer, stdin)) {
        size_t length = strlen(buffer), i = 0;
        // What stands before the next word if it is not a word: nothing to say, the start of a sentence, or unknown.
        enum { WORD, START, UNKNOWN } before = UNKNOWN;
        bool first = true;
        while (i < length) {
            u8 c = buffer[i];
            if (letter(buffer + i)) {
                size_t j = i;
                while (j < length) {
                    int l = letter(buffer + j), k = l ? 0 : joint(buffer + j);
                    if (l) j += l;
                    else if (k && letter(buffer + j + k)) j += k;
                    else break;
                }
                // A line may begin in the middle of a sentence: a capital tells.
                if (first && lower(letterAt(buffer + i)) != letterAt(buffer + i)) before = START;
                w.assign(buffer + i, j - i);
                fold(w);
                i = j;
                if (before != WORD) put(before == START ? start : unknown);
                auto found = id.find(w);
                if (found == id.end()) {
                    before = UNKNOWN;
                } else {
                    put(found->second);
                    before = WORD;
                }
                first = false;
            } else if (c == '.' || c == '!' || c == '?') {
                before = START;
                first = false;
                i++;
            } else if (c == 0xE2) {
                i += 3;  // a dash, an ellipsis or a quotation mark
            } else {
                if (!strchr(" ,\n\r-\"", c) && c != 0xC2) {
                    before = UNKNOWN;
                    first = false;
                }
                i++;
            }
        }
    }
    fclose(out);
}
