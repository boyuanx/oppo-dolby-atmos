# Studio builder notices

[Studio 1.4.0 source and build instructions](https://github.com/boyuanx/oppo-dolby-atmos/tree/v1.4.0) are available under the terms in LICENSE and NOTICE.md.

The compiled Studio EQ and bt13 adapter include the TxDolby stereo processor from revision `2d35615060f9986a2774dcaf17df19605c956d01`, with Studio's workspace and bass changes. The author has authorized inclusion of the compiled processor in this builder. The project's MPL grant applies to the original Studio code.

The native libraries use Android Open Source Project headers, including Fast Message Queue templates (AidlMessageQueue.h, Copyright 2020 The Android Open Source Project, and MessageQueueBase.h, Copyright 2016 The Android Open Source Project). See Apache-2.0.txt for the license. LLVM libc++ headers are covered by the same license with the additional exceptions in LLVM-exceptions.txt.

The builder includes a project-built decoder shim named libdmshal.so. The separate Xiaomi library with that name comes from the local ROM. Keep the generated KernelSU ZIP private.
