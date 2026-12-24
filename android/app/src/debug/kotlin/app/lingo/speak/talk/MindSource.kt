package app.lingo.speak.talk

import app.lingo.speak.models.ModelStore
import java.io.File

/** On an emulator a small model copied to files/models/mind/dev.litertlm takes the place of the real one. */
fun mindFile(store: ModelStore): MindFile? = store.file("mind/dev.litertlm").takeIf { it.exists() }?.let { MindFile(it, 1280) }
    ?: store.file("mind/gemma-4-E2B-it.litertlm").takeIf { store.ready("mind") }?.let { MindFile(it, 4096) }

class MindFile(val file: File, val tokens: Int)
