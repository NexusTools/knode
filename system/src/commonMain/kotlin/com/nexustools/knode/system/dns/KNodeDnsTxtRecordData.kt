package com.nexustools.knode.system.dns

/**
 * `TXT` record payload preserving individual character-string chunks.
 */
data class KNodeDnsTxtRecordData(
    val entries: List<String>
) : KNodeDnsRecordData
