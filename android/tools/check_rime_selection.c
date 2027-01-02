// SPDX-License-Identifier: LGPL-2.1-or-later
// Check delivered text after a candidate tap. This is separate from the timed, read-only replay.
#include <rime_api.h>
#include <stdio.h>
#include <string.h>

int main(int argc, char **argv) {
    if (argc != 3) return 1;
    RimeApi *api = rime_get_api();
    if (!RIME_PROVIDED(api, select_candidate)) return 2;
    RIME_STRUCT(RimeTraits, traits);
    RIME_MODULE_LIST(modules, "default", "deployer", "lua", "octagram", "predict");
    traits.shared_data_dir = argv[1];
    traits.user_data_dir = argv[2];
    traits.app_name = "rime.fuyao_replay";
    traits.log_dir = "";
    traits.min_log_level = 2;
    traits.modules = modules;
    api->setup(&traits);
    api->initialize(&traits);
    char keys[129];
    int index;
    while (scanf("%128[a-z] %d\n", keys, &index) == 2) {
        if (index < 0 || index >= 16) return 4;
        RimeSessionId id = api->create_session();
        if (!id || !api->select_schema(id, "fuyao_rime")) return 3;
        api->set_option(id, "ascii_mode", 0);
        api->set_option(id, "_no_learning", 1);
        api->set_option(id, "fuyao_host_conversion", 1);
        for (char *p = keys; *p; ++p)
            if (!api->process_key(id, *p, 0)) return 5;
        if (!api->select_candidate(id, (size_t)index)) return 6;
        RIME_STRUCT(RimeCommit, commit);
        if (api->get_commit(id, &commit)) {
            const char *remaining = api->get_input(id);
            puts(remaining && *remaining ? "" : commit.text);
            api->free_commit(&commit);
        } else {
            puts("");
        }
        api->destroy_session(id);
    }
    api->finalize();
    return 0;
}
