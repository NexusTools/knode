package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord

internal data class DnsWireAnswer(
    val typeName: String,
    val ttl: Int,
    val address: String? = null,
    val name: String? = null,
    val mx: KNodeDnsMxRecord? = null,
    val txt: List<String>? = null,
    val srv: KNodeDnsSrvRecord? = null,
    val soa: KNodeDnsSoaRecord? = null
)
