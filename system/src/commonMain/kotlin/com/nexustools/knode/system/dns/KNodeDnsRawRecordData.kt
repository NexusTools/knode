package com.nexustools.knode.system.dns

/**
 * Unparsed raw `RDATA` payload for unsupported or vendor-specific DNS RR types.
 */
class KNodeDnsRawRecordData(
    val rawBytes: ByteArray
) : KNodeDnsRecordData
