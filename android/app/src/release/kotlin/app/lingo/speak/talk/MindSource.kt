package app.lingo.speak.talk

import app.lingo.speak.models.ModelStore
import java.io.File

/** The language model of the phone, or null when it was not downloaded. */
fun mindFile(store: ModelStore): MindFile? = store.file("mind/gemma-4-E2B-it.litertlm").takeIf { store.ready("mind") }?.let { MindFile(it, 4096) }

class MindFile(val file: File, val tokens: Int)
