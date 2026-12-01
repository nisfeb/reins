package io.nisfeb.reins.ui

/** The speech models and engine the desktop build carries, as Android's; none when built without them. */
actual val bundledCredits: List<Credit> =
    if (VoiceModels.present("stt") || VoiceModels.present("tts")) voiceCredits else emptyList()
