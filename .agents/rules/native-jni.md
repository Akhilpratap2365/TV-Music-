---
trigger: glob
globs: "app/src/main/cpp/**, native/**"
---
# Native C++17, JNI & NDK Rules

- **JNI Security Audit:** Consult `android-jni-security` when modifying or auditing JNI boundaries (`jni/*.cpp`, `bitperfect/*.cpp`, `dsd/**`).
- **JNI Boundary Safety:** Validate every `jbyteArray`/`jfloatArray`/direct buffer pointer, offset, and length before dereferencing; guard against integer overflow on frame/byte calculations; never hardcode secrets or keys in C++.
- **JVM Exceptions & Reference Lifecycle:** Call `env->ExceptionCheck()` after any JNI call that can throw before invoking further JNI functions. Release `Get*ArrayElements`/`GetStringUTFChars` on every exit path, call `DeleteLocalRef` inside loops, and pair `NewGlobalRef` with `DeleteGlobalRef` on teardown. Never use a `JNIEnv*` across threads without attaching/detaching cleanly.
- **Real-Time Audio Thread Discipline:** Oboe (`bitchord_exclusive`), Direct USB (`bitchord_usb`), and DSP/LoopMix audio callbacks must be strictly lock-free, allocation-free, and non-blocking (no `malloc`/`new`, no blocking mutexes, no disk/network/JNI calls on the audio thread).
- **Build, ABI & Symbol Hygiene:** Preserve `-Wl,-z,max-page-size=16384` (16 KB Android 15+ page alignment), `-fvisibility=hidden`, and `bitperfect/exports.map` on shared libs. Respect per-target math flags (`bitchord_analysis` and `bitchord_dsd` require exact IEEE without `-ffast-math`; only `bitchord_loopmix` permits `-ffast-math`).

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
