package com.nexustools.knode.modules.stringdecoder

import com.nexustools.knode.api.KNodeStringDecoderModule

/**
 * Native/JVM `node:string_decoder` implementation backed by [DefaultStringDecoderModule].
 */
actual object KNodeStringDecoderApi : KNodeStringDecoderModule by DefaultStringDecoderModule
