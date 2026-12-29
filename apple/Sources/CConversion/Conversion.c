// SPDX-License-Identifier: LGPL-2.1-or-later
#include "Conversion.h"
#include <pthread.h>
#include <stdint.h>
#include <string.h>

// Both platforms link Lua 5.4 with librime but distribute only the Rime headers.
// Keep the Lua ABI private. There is no interaction with a scheme's Lua state.
typedef struct lua_State lua_State;
typedef int (*lua_CFunction)(lua_State *);
typedef int (*lua_KFunction)(lua_State *, int, intptr_t);
extern lua_State *luaL_newstate(void);
extern void lua_close(lua_State *);
extern void luaL_requiref(lua_State *, const char *, lua_CFunction, int);
extern int luaopen_base(lua_State *), luaopen_math(lua_State *), luaopen_string(lua_State *);
extern int luaopen_table(lua_State *), luaopen_utf8(lua_State *), luaopen_os(lua_State *);
extern int luaL_loadbufferx(lua_State *, const char *, size_t, const char *, const char *);
extern int lua_pcallk(lua_State *, int, int, int, intptr_t, lua_KFunction);
extern void lua_settop(lua_State *, int);
extern void lua_pushvalue(lua_State *, int);
extern const char *lua_pushlstring(lua_State *, const char *, size_t);
extern void lua_pushboolean(lua_State *, int);
extern const char *lua_tolstring(lua_State *, int, size_t *);

static const char source[] =
#include "../../../shared/ConversionRules.inc"
;

static lua_State *new_rules(void) {
    lua_State *L = luaL_newstate();
    if (!L) return NULL;
    luaL_requiref(L, "_G", luaopen_base, 1);
    luaL_requiref(L, "math", luaopen_math, 1);
    luaL_requiref(L, "string", luaopen_string, 1);
    luaL_requiref(L, "table", luaopen_table, 1);
    luaL_requiref(L, "utf8", luaopen_utf8, 1);
    luaL_requiref(L, "os", luaopen_os, 1);
    lua_settop(L, 0);
    // Compile this constant once. Only the three arguments below contain user data.
    if (luaL_loadbufferx(L, source, sizeof(source) - 1, "conversion", "t") ||
        lua_pcallk(L, 0, 1, 0, 0, NULL)) {
        lua_close(L);
        return NULL;
    }
    return L;
}

char *fy_convert(const char *text, bool manual, bool pinyin) {
    if (!text || !*text || strlen(text) > 576) return NULL;
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static lua_State *L;
    char *copy = NULL;
    pthread_mutex_lock(&lock);
    if (!L) L = new_rules();
    if (L) {
        lua_pushvalue(L, 1);
        lua_pushlstring(L, text, strlen(text));
        lua_pushboolean(L, manual);
        lua_pushboolean(L, pinyin);
        if (lua_pcallk(L, 3, 1, 0, 0, NULL) == 0) {
            size_t length;
            const char *result = lua_tolstring(L, -1, &length);
            if (result && length && length <= 16384) copy = strndup(result, length);
        }
        lua_settop(L, 1);
    }
    pthread_mutex_unlock(&lock);
    return copy;
}
