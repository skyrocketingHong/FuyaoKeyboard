// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include <stdbool.h>
#ifdef __cplusplus
extern "C" {
#endif
// Returns owned UTF-8 lines or NULL. Call free after copying.
char *fy_convert(const char *text, bool manual, bool pinyin);
#ifdef __cplusplus
}
#endif
