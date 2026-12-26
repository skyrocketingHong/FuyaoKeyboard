// SPDX-License-Identifier: LGPL-3.0-or-later
// Run with ICU 79 and rime-stroke 1e8fff9 on stdin. Output is indexed by U+4E00..U+9FFF.
#include <unicode/ucol.h>
#include <unicode/uset.h>
#include <unicode/utf8.h>
#include <algorithm>
#include <iostream>
#include <map>
#include <stdexcept>
#include <string>
#include <vector>

using namespace std;

constexpr int first = 0x4e00, endHan = 0xa000;

// CLDR emits FDD0 index labels at the start of each Unihan radical bucket.
// Sort at primary strength, with the header first for equal primary keys.
vector<int> buckets(const char *locale) {
    UErrorCode status = U_ZERO_ERROR;
    auto collator = ucol_open(locale, &status);
    if (U_FAILURE(status)) throw runtime_error(u_errorName(status));
    ucol_setStrength(collator, UCOL_PRIMARY);
    auto set = uset_openEmpty();
    ucol_getContractionsAndExpansions(collator, set, nullptr, false, &status);
    using Entry = pair<string, int>;
    vector<Entry> entries;
    auto insert = [&](UChar *text, int length, int id) {
        uint8_t key[64];
        int n = ucol_getSortKey(collator, text, length, key, sizeof(key));
        if (n > sizeof(key)) throw runtime_error("long key");
        entries.emplace_back(string(reinterpret_cast<char *>(key), n), id);
    };
    for (int i = 0; i < uset_getItemCount(set); ++i) {
        UChar text[64];
        int n = uset_getItem(set, i, nullptr, nullptr, text, 64, &status);
        if (n == 2 && text[0] == 0xfdd0) insert(text, n, -text[1]);
    }
    if (U_FAILURE(status)) throw runtime_error(u_errorName(status));
    for (UChar ch = first; ch < endHan; ++ch) insert(&ch, 1, ch);
    uset_close(set);
    ucol_close(collator);
    sort(entries.begin(), entries.end());
    int header = 0;
    vector<int> result(endHan);
    for (const auto &[key, id] : entries) {
        if (id < 0) header = -id;
        else result[id] = header;
    }
    return result;
}

int main() {
    auto radical = buckets("zh@collation=unihan");
    map<int, vector<string>> orders;
    string line;
    while (getline(cin, line)) {
        int i = 0;
        UChar32 cp;
        U8_NEXT(line.data(), i, line.size(), cp);
        if (cp < first || cp >= endHan || line[i] != '\t') continue;
        auto order = line.substr(i + 1);
        if (order.empty() || order.find_first_not_of("hspnz") != string::npos) throw runtime_error("invalid order");
        orders[cp].push_back(order);
    }
    for (int cp = first; cp < endHan; ++cp) {
        auto &variants = orders.at(cp);
        // Prefer the supplementary mainland order where supplied. Its length is
        // also the displayed count, so a complete filter always matches its group.
        const auto &order = variants.back();
        if (!radical[cp] || order.size() > 64) throw runtime_error("invalid record");
        cout.put(radical[cp] >> 8).put(radical[cp] & 255).put(order.size());
        auto digit = [](char c) { return string("hspnz").find(c); };
        for (size_t i = 0; i < order.size(); i += 2) {
            int low = i + 1 < order.size() ? digit(order[i + 1]) : 0;
            cout.put(digit(order[i]) * 16 + low);
        }
    }
}
