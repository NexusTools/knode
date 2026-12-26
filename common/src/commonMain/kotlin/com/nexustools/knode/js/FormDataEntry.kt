package com.nexustools.knode.js

/**
 * Entry stored inside a [FormData] collection.
 */
sealed interface FormDataEntry {
    data class TextValue(val value: String) : FormDataEntry

    data class FileValue(val blob: Blob, val filename: String) : FormDataEntry
}
