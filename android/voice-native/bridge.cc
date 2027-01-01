// SPDX-License-Identifier: LGPL-2.1-or-later
#include <jni.h>
#include <cstdlib>
#include <memory>
#include <string>
#include <vector>
#include "sherpa-onnx/csrc/offline-recognizer.h"
#include "sherpa-onnx/csrc/silero-vad-model.h"
#include "onnxruntime_c_api.h"

namespace {
// The private worker serializes all Binder calls, including shutdown.
std::unique_ptr<sherpa_onnx::OfflineRecognizer> recognizer;
std::unique_ptr<sherpa_onnx::SileroVadModel> vad;
std::string build_id;
bool htp = false;
bool executed = false;

std::string utf(JNIEnv *env, jstring value) {
  const char *data = env->GetStringUTFChars(value, nullptr);
  if (!data) throw std::bad_alloc();
  std::string result(data);
  env->ReleaseStringUTFChars(value, data);
  return result;
}

void fail(JNIEnv *env) {
  if (!env->ExceptionCheck())
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "Offline inference failed");
}
}  // namespace

// Hooks in the pinned sources run only after the respective native API succeeds.
extern "C" void VoiceHtpBuild(const char *id) { build_id = id ? id : ""; }
extern "C" void VoiceExecuted(bool qnn) { executed = htp == qnn; }

#define BRIDGE(method) Java_ing_fuyaoskyrocket_keyboard_input_voice_NativeSpeech_##method

extern "C" JNIEXPORT jstring JNICALL BRIDGE(open)(
    JNIEnv *env, jobject, jstring model, jstring tokens, jstring cache,
    jstring libraries, jstring language, jboolean itn) try {
  recognizer.reset();
  build_id.clear();
  sherpa_onnx::OfflineRecognizerConfig config;
  auto &m = config.model_config;
  m.tokens = utf(env, tokens);
  m.num_threads = 2;
  m.sense_voice.model = utf(env, model);
  m.sense_voice.language = utf(env, language);
  m.sense_voice.use_itn = itn;
  auto &q = m.sense_voice.qnn_config;
  q.context_binary = utf(env, cache);
  htp = !q.context_binary.empty();
  m.provider = htp ? "qnn" : "cpu";
  if (htp) {
    const auto dir = utf(env, libraries);
    if (setenv("ADSP_LIBRARY_PATH", dir.c_str(), 1) != 0) {
      fail(env);
      return nullptr;
    }
    q.backend_lib = dir + "/libQnnHtp.so";
    q.system_lib = dir + "/libQnnSystem.so";
  }
  if (!config.Validate()) {
    fail(env);
    return nullptr;
  }
  recognizer = std::make_unique<sherpa_onnx::OfflineRecognizer>(config);
  return env->NewStringUTF(htp ? build_id.c_str() : OrtGetApiBase()->GetVersionString());
} catch (...) {
  fail(env);
  return nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL BRIDGE(decode)(
    JNIEnv *env, jobject, jfloatArray audio) try {
  const int n = env->GetArrayLength(audio);
  if (!recognizer || n < 400 || n > 160000) {
    fail(env);
    return nullptr;
  }
  std::vector<float> pcm(n);
  env->GetFloatArrayRegion(audio, 0, n, pcm.data());
  auto stream = recognizer->CreateStream();
  stream->AcceptWaveform(16000, pcm.data(), n);
  executed = false;
  recognizer->DecodeStream(stream.get());
  if (!executed) {
    fail(env);
    return nullptr;
  }
  // Standard UTF-8, including non-BMP characters. Do not log model output.
  const auto &text = stream->GetResult().text;
  auto out = env->NewByteArray(text.size());
  if (out) env->SetByteArrayRegion(out, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
  return out;
} catch (...) {
  fail(env);
  return nullptr;
}

extern "C" JNIEXPORT jint JNICALL BRIDGE(resetVad)(
    JNIEnv *env, jobject, jstring file) try {
  if (!vad) {
    sherpa_onnx::VadModelConfig config;
    config.silero_vad.model = utf(env, file);
    config.silero_vad.window_size = 512;
    vad = std::make_unique<sherpa_onnx::SileroVadModel>(config);
  }
  vad->Reset();
  return vad->WindowSize();
} catch (...) {
  fail(env);
  return 0;
}

extern "C" JNIEXPORT jfloat JNICALL BRIDGE(probability)(
    JNIEnv *env, jobject, jfloatArray frame) try {
  float pcm[576];
  const int n = env->GetArrayLength(frame);
  if (!vad || n != vad->WindowSize() || n > 576) {
    fail(env);
    return 0;
  }
  env->GetFloatArrayRegion(frame, 0, n, pcm);
  return vad->Compute(pcm, n);
} catch (...) {
  fail(env);
  return 0;
}

extern "C" JNIEXPORT void JNICALL BRIDGE(close)(JNIEnv *, jobject) {
  vad.reset();
  recognizer.reset();
}
