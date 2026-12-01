package io.nisfeb.reins.ui

/** The speech models and engine reins carries for dictation and its voice, on Android and the desktop. */
val voiceCredits: List<Credit> = listOf(
    Credit(
        "Speech recognition model: Kroko ASR (English, streaming)",
        "Banafo", "CC BY-SA 4.0", "https://huggingface.co/Banafo/Kroko-ASR",
    ),
    Credit(
        "Voice: Piper hfc_male (medium)",
        "Piper voices by Michael Hansen, trained on the Hi-Fi-CAPTAIN corpus by NICT",
        "Voice data CC BY-NC-SA 4.0 (non-commercial use)",
        "https://ast-astrec.nict.go.jp/en/release/hi-fi-captain/",
    ),
    Credit(
        "Pronunciation dictionary: sherpa-onnx's English lexicon, built from the CMU Pronouncing Dictionary",
        "Carnegie Mellon University", "BSD 2-Clause", "https://github.com/cmusphinx/cmudict",
    ),
    Credit(
        "Pronunciation dictionary: and from eSpeak NG's English word list",
        "The eSpeak NG contributors", "GPL 3.0", "https://github.com/espeak-ng/espeak-ng",
    ),
    Credit(
        "Speech engine: sherpa-onnx, with ONNX Runtime",
        "k2-fsa (Next-gen Kaldi) and Microsoft", "Apache 2.0 and MIT", "https://github.com/k2-fsa/sherpa-onnx",
    ),
)
