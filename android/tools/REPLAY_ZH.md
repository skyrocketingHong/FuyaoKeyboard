[English](REPLAY.md)

# 原生拼音与 Rime 主机回放

[对照工具](native_replay.py)使用 24 条合成输入，常用词、整句、简拼、错拼各 6 条。原生组从 FuyaoRime 全量 ZIP 构建并校验本地索引，在 JVM 上运行 Android 的 Kotlin 解码器。可选对照组分别运行关闭万象和开启万象的 FuyaoRime 方案，另可用本地 CPU 模型重排原生候选。原生组导入默认普通话词表，Rime 组按实际部署的方案加载词库，包含扩展词表。

## 运行方法

从 Keyboard 仓库的 `android/` 目录运行。准备 Python 3.11 或更新版本和 [Android 构建环境](../../docs/BUILD_ZH.md)。Gradle 离线编译需要本地已有依赖缓存。将 `PACKAGE` 设为可信全量 ZIP 的绝对路径，将 `SHA256` 设为该文件的预期摘要。主机工具按同级目录定位 [FuyaoKeyboardLM](https://github.com/skyrocketingHong/FuyaoKeyboardLM) 仓库。

先检查统计规则，再单独运行原生组。

```sh
python3 -m unittest discover -s tools -p test_native_replay.py
python3 tools/native_replay.py --compile --package "$PACKAGE" --sha256 "$SHA256" \
  --output app/build/replay/native.json
```

两组 Rime 回放需要 macOS、鼠须管、C 编译器和 FuyaoKeyboardLM 的 Python 环境。以下命令用同一个 ZIP 准备两份独立部署缓存，依次输出关闭万象和开启万象的目录。回放会运行配置包中的 Lua 代码，仅使用可信来源和干净的回放缓存。

```sh
(
  cd ../../FuyaoKeyboardLM
  python3 - "$PACKAGE" "$SHA256" <<'PY'
import sys
from fuyao_keyboard_lm.replay.engine import prepare
for grammar in (False, True):
    print(prepare("fuyao_rime", sys.argv[1:], grammar=grammar))
PY
)
```

将 `OFF` 和 `ON` 分别设为上一步输出的两处 `FuyaoKeyboardLM/data/.rime-v2/` 子目录，将 `MODEL` 设为 `FuyaoKeyboardLM/artifacts/` 下的 Android 模型 ZIP 路径。省略相应的可选参数即可跳过该组。

```sh
python3 tools/native_replay.py --compile --package "$PACKAGE" --sha256 "$SHA256" \
  --rime-off "$OFF" --rime-on "$ON" --model "$MODEL" \
  --output app/build/replay/comparison.json
```

成功时打印命中数并新建 JSON 报告。缺少可选资源的组标为 `not_run`。摘要不符、部署不匹配、回放进程失败或输出文件已存在时停止。源码变化后请重新编译。工具自动删除临时副本和索引，报告和部署缓存可按需保留。

## 报告口径

- `input` 保留实际按键，`preedit` 记录最后一键后的预编辑文本。原生组逐键调用键盘的预编辑逻辑，模型组沿用同一份分词结果。
- `top1`、`top3`、`top16` 分别统计首选、前三、前十六项中完整命中目标的次数。排名为零表示未命中。原生候选须覆盖全部输入，Rime 的[选词校验](check_rime_selection.c)会在独立会话中核实目标文本已上屏且无剩余输入。只命中前缀不计入。
- 未命中时先保留公共前缀，将其余部分改输为全拼。若仍未命中，再清空输入，按固定词段重输。`backspaces` 统计删除的按键数，`extra_picks_on_resolved` 统计成功案例中间各次选词和最后一次选择非首选的次数，`unresolved` 统计重试后仍未完成的条数。这些操作量均根据实测候选按固定流程估算。
- 中位数和 p95 统计预热后逐键输入完整编码的耗时，含主机 JSON 通信。[模型组](HostReplay.kt)仅在原生首选覆盖全码且无需纠错时请求重排，将末次排序时间计入原生解码耗时。模型使用空上下文和同一 ZIP 内的基础词表，不加载个人历史。模型和原生解码器分进程回放。
- RSS 取采样时的最大驻留内存。原生组和 Rime 组分别统计各自的解码进程，模型组只统计排序 JVM 与 CPU 推理进程的合计值。查询耗时不含索引构建、模型启动和选词校验。主机数据仅适用于这批样本，不能据此推算 Android 真机延迟和日常输入准确率。
