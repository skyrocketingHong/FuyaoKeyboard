"""Customize a fresh, SHA-256 verified sherpa-onnx 2.0.3 source tree."""
from pathlib import Path
from shutil import copyfile
import sys

root = Path(sys.argv[1]) / 'sherpa-onnx'
jni = root / 'jni'
src = root / 'csrc'

def replace(path, before, after):
    text = path.read_text()
    assert text.count(before) == 1, (path, before)
    path.write_text(text.replace(before, after))

copyfile(Path(__file__).with_name('bridge.cc'), jni / 'bridge.cc')
replace(jni / 'CMakeLists.txt', 'add_library(sherpa-onnx-jni SHARED ${sources})',
        'add_library(sherpa-onnx-jni SHARED bridge.cc)')
replace(jni / 'sherpa-onnx-symbols.lds', 'Java_com_k2fsa_sherpa_onnx*',
        'Java_ing_fuyaoskyrocket_keyboard_input_voice_NativeSpeech_*')
qnn = src / 'qnn'
replace(qnn / 'qnn-backend.cc', '#include "QnnInterface.h"', '''#include "QnnInterface.h"
#include "HTP/QnnHtpCommon.h"
extern "C" void VoiceHtpBuild(const char *);''')
replace(qnn / 'qnn-backend.cc', '      qnn_interface_ = p->QNN_INTERFACE_VER_NAME;', '''
      if (p->backendId != QNN_BACKEND_ID_HTP) continue;
      qnn_interface_ = p->QNN_INTERFACE_VER_NAME;
      const char *build = nullptr;
      if (qnn_interface_.backendGetBuildId(&build) == QNN_SUCCESS) VoiceHtpBuild(build);''')
replace(qnn / 'offline-sense-voice-model-qnn.cc',
        '    const auto &context_binary = config_.sense_voice.qnn_config.context_binary;\n\n    if (context_binary.empty())',
        '''    if (!backend_->IsInitialized()) SHERPA_ONNX_EXIT(-1);
    const auto &context_binary = config_.sense_voice.qnn_config.context_binary;

    if (context_binary.empty())''')
for path in [qnn / 'qnn-model.cc', src / 'offline-sense-voice-model.cc']:
    replace(path, 'namespace sherpa_onnx {', '''extern "C" void VoiceExecuted(bool);
namespace sherpa_onnx {''')
replace(qnn / 'qnn-model.cc', '    SHERPA_ONNX_QNN_CHECK(ret, "Failed to run graphExecute");',
        '''    SHERPA_ONNX_QNN_CHECK(ret, "Failed to run graphExecute");
    VoiceExecuted(true);''')
replace(qnn / 'qnn-model.cc', '              saveBuffer.size());', '              writtenBufferSize);')
cpu = src / 'offline-sense-voice-model.cc'
assert cpu.read_text().count('return std::move(ans[0]);') == 2
cpu.write_text(cpu.read_text().replace('return std::move(ans[0]);',
                                        'VoiceExecuted(false);\n    return std::move(ans[0]);'))
