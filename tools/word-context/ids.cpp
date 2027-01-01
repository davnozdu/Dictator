// ids <lang.words> <out.ids>   < text, one line of dialogue or one paragraph a line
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

static bool letter(const char* s) { return (u8)s[0] == 0xD0 || (u8)s[0] == 0xD1; }

// Lower case, and е for ё.
static void fold(string& s) {
    for (size_t i = 0; i + 1 < s.size(); i++) {
        u8 a = s[i], b = s[i + 1];
        if (a == 0xD0) {
            if (b == 0x81) s[i + 1] = (char)0xB5;
            else if (b >= 0x90 && b <= 0x9F) s[i + 1] = b + 0x20;
            else if (b >= 0xA0 && b <= 0xAF) { s[i] = (char)0xD1; s[i + 1] = b - 0x20; }
            i++;
        } else if (a == 0xD1) {
            if (b == 0x91) { s[i] = (char)0xD0; s[i + 1] = (char)0xB5; }
            i++;
        }
    }
}

int main(int argc, char** argv) {
    if (argc < 3) return 1;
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
                    if (letter(buffer + j)) j += 2;
                    else if (buffer[j] == '-' && j + 1 < length && letter(buffer + j + 1)) j++;
                    else break;
                }
                w.assign(buffer + i, j - i);
                // A line may begin in the middle of a sentence: a capital tells.
                if (first && (u8)w[0] == 0xD0 && (u8)w[1] < 0xB0) before = START;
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
