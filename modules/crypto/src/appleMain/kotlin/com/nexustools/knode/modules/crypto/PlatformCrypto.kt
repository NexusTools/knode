@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.experimental.ExperimentalNativeApi::class,
    KNodeInternalNativeSpi::class
)

package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.apple.AppleSecureRandom
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.native.ref.createCleaner
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFNumberSInt32Type
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecKeyCopyExternalRepresentation
import platform.Security.SecKeyCopyPublicKey
import platform.Security.SecKeyCreateRandomKey
import platform.Security.SecKeyCreateSignature
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyVerifySignature
import platform.Security.kSecAttrIsPermanent
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecAttrKeyTypeRSA
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA1
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA256
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA384
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA512
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA1
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA384
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA512

internal actual object PlatformCrypto {
    actual fun getHashes(): List<String> =
        listOf("md5", "sha1", "sha256", "sha384", "sha512")

    actual fun getCiphers(): List<String> = listOf(
        "aes-128-cbc", "aes-192-cbc", "aes-256-cbc",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
        "aes-128-ecb", "aes-192-ecb", "aes-256-ecb"
    )

    actual fun createHash(algorithm: String): KNodeCryptoHash {
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return AppleHash(norm)
    }

    actual fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return AppleHmac(norm, key.toByteArray())
    }

    actual fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = AppleCipher(
        AppleCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = true,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    actual fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = AppleDecipher(
        AppleCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = false,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    actual fun randomBytes(size: Int): KNodeBuffer =
        KNodeBuffer.wrap(AppleSecureRandom.nextBytes(size))

    actual fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val prf = when (CryptoAlgorithmParser.normalizeDigest(digest)) {
            "sha1" -> 1u
            "sha256" -> 3u
            "sha384" -> 4u
            "sha512" -> 5u
            else -> throw KNodeException("Unsupported PBKDF2 digest '$digest'", code = "ERR_CRYPTO_INVALID_DIGEST")
        }
        val pwd = password.toByteArray()
        val slt = salt.toByteArray()
        val emptyDummy = ByteArray(1)
        val out = ByteArray(keylen)
        val rc = emptyDummy.usePinned { emptyPin ->
            pwd.usePinned { pPin ->
                slt.usePinned { sPin ->
                    out.usePinned { oPin ->
                        fnCCKeyDerivationPBKDF(
                            2u, // kCCPBKDF2
                            if (pwd.isEmpty()) emptyPin.addressOf(0) else pPin.addressOf(0),
                            pwd.size.toULong(),
                            if (slt.isEmpty()) emptyPin.addressOf(0) else sPin.addressOf(0),
                            slt.size.toULong(),
                            prf,
                            iterations.toUInt(),
                            oPin.addressOf(0),
                            keylen.toULong()
                        )
                    }
                }
            }
        }
        if (rc != 0) {
            throw KNodeException("CCKeyDerivationPBKDF failed ($rc)", code = "ERR_CRYPTO_PBKDF2")
        }
        return KNodeBuffer.wrap(out)
    }

    actual fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        if (Ed25519Codec.isEd25519Pem(privateKeyPem)) {
            return KNodeBuffer.wrap(
                Ed25519Codec.signPem(data.toByteArray(), privateKeyPem) { sha512Bytes(it) }
            )
        }
        val isRsa = PemDerCodec.isRsaPem(privateKeyPem)
        val secKey = importSecKey(privateKeyPem, isPrivate = true, isRsa = isRsa)
        try {
            val sigAlg = secSignatureAlgorithm(algorithm ?: "sha256", isRsa)
            val dataCf = bytesToCfData(data.toByteArray())
            try {
                return memScoped {
                    val errVar = alloc<CFErrorRefVar>()
                    val sigData = try {
                        SecKeyCreateSignature(secKey, sigAlg, dataCf, errVar.ptr)
                            ?: throw KNodeException("SecKeyCreateSignature failed", code = "ERR_CRYPTO_SIGN")
                    } finally {
                        errVar.value?.let { CFRelease(it) }
                    }
                    try {
                        KNodeBuffer.wrap(cfDataToBytes(sigData))
                    } finally {
                        CFRelease(sigData)
                    }
                }
            } finally {
                CFRelease(dataCf)
            }
        } finally {
            CFRelease(secKey)
        }
    }

    actual fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean {
        if (Ed25519Codec.isEd25519Pem(publicKeyPem)) {
            return Ed25519Codec.verifyPem(
                message = data.toByteArray(),
                publicKeyPem = publicKeyPem,
                signature = signature.toByteArray(),
                sha512 = { sha512Bytes(it) }
            )
        }
        val isRsa = PemDerCodec.isRsaPem(publicKeyPem)
        val secKey = importSecKey(publicKeyPem, isPrivate = false, isRsa = isRsa)
        try {
            val sigAlg = secSignatureAlgorithm(algorithm ?: "sha256", isRsa)
            val dataCf = bytesToCfData(data.toByteArray())
            val sigCf = bytesToCfData(signature.toByteArray())
            return try {
                memScoped {
                    val errVar = alloc<CFErrorRefVar>()
                    try {
                        SecKeyVerifySignature(secKey, sigAlg, dataCf, sigCf, errVar.ptr)
                    } finally {
                        errVar.value?.let { CFRelease(it) }
                    }
                }
            } finally {
                CFRelease(dataCf)
                CFRelease(sigCf)
            }
        } finally {
            CFRelease(secKey)
        }
    }

    actual fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        val normType = type.trim().lowercase()
        if (normType == "ed25519") {
            val seed = AppleSecureRandom.nextBytes(32)
            val (pubPem, privPem) = Ed25519Codec.generateKeyPairPem(seed) { sha512Bytes(it) }
            return KNodeCryptoKeyPair(publicKeyPem = pubPem, privateKeyPem = privPem)
        }
        val keyTypeVal: Any?
        val bitCount: Int
        val ecCurveName: String?
        when (normType) {
            "rsa" -> {
                keyTypeVal = kSecAttrKeyTypeRSA
                bitCount = options.modulusLength
                ecCurveName = null
            }
            "ec" -> {
                keyTypeVal = kSecAttrKeyTypeECSECPrimeRandom
                ecCurveName = PemDerCodec.normalizeCurveName(options.namedCurve ?: "prime256v1")
                bitCount = when (ecCurveName) {
                    "secp256r1" -> 256
                    "secp384r1" -> 384
                    "secp521r1" -> 521
                    else -> 256
                }
            }
            else -> throw KNodeException("Unsupported key pair type '$type' on Apple Security", code = "ERR_CRYPTO_INVALID_KEYTYPE")
        }

        val attrs = createKeyAttrsDict(keyTypeVal, keyClass = null, keyBits = bitCount, permanent = false)
        try {
            val privKey = memScoped {
                val errVar = alloc<CFErrorRefVar>()
                try {
                    SecKeyCreateRandomKey(attrs, errVar.ptr)
                        ?: throw KNodeException("SecKeyCreateRandomKey failed", code = "ERR_CRYPTO_KEYGEN")
                } finally {
                    errVar.value?.let { CFRelease(it) }
                }
            }
            try {
                val pubKey = SecKeyCopyPublicKey(privKey)
                    ?: throw KNodeException("SecKeyCopyPublicKey failed", code = "ERR_CRYPTO_KEYGEN")
                try {
                    val rawPriv = copyExternalRep(privKey)
                    val rawPub = copyExternalRep(pubKey)
                    return if (normType == "rsa") {
                        val pkcs8 = PemDerCodec.wrapPkcs1PrivateToPkcs8(rawPriv)
                        val comps = PemDerCodec.extractRsaPublicComponents(
                            PemDerCodec.formatPem("RSA PUBLIC KEY", rawPub)
                        )
                        val spki = PemDerCodec.buildRsaSpkiDer(comps.modulusBe, comps.exponentBe)
                        KNodeCryptoKeyPair(
                            publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", spki),
                            privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", pkcs8)
                        )
                    } else {
                        val curve = ecCurveName!!
                        val cLen = PemDerCodec.curveCoordSize(curve)
                        // Apple SecKeyCopyExternalRepresentation for EC returns 04 || X || Y || D (private) and 04 || X || Y (public)
                        val xBe = rawPub.copyOfRange(1, 1 + cLen)
                        val yBe = rawPub.copyOfRange(1 + cLen, 1 + cLen * 2)
                        val dBe = rawPriv.copyOfRange(1 + cLen * 2, 1 + cLen * 3)
                        KNodeCryptoKeyPair(
                            publicKeyPem = PemDerCodec.formatPem("PUBLIC KEY", PemDerCodec.buildEcSpkiDer(curve, xBe, yBe)),
                            privateKeyPem = PemDerCodec.formatPem("PRIVATE KEY", PemDerCodec.buildEcPkcs8Der(curve, xBe, yBe, dBe))
                        )
                    }
                } finally {
                    CFRelease(pubKey)
                }
            } finally {
                CFRelease(privKey)
            }
        } finally {
            CFRelease(attrs)
        }
    }

    private fun importSecKey(pem: String, isPrivate: Boolean, isRsa: Boolean): platform.Security.SecKeyRef {
        val rawData: ByteArray
        val bitCount: Int
        if (isRsa) {
            if (isPrivate) {
                val comps = PemDerCodec.extractRsaPrivateComponents(pem)
                bitCount = comps.modulusBe.size * 8
                val block = PemDerCodec.parsePem(pem)
                rawData = if (block.label == "RSA PRIVATE KEY") {
                    block.der
                } else {
                    // Unwrap PKCS#8 outer header -> PKCS#1 RSAPrivateKey DER
                    val compsAll = PemDerCodec.extractRsaPrivateComponents(pem)
                    PemDerCodec.parsePem(pem).der.let { der ->
                        // Find inner PKCS#1 octet string
                        var idx = 4
                        while (idx + 1 < der.size && der[idx].toInt() != 0x04) idx++
                        val lenB = der[idx + 1].toInt() and 0xFF
                        val off = if (lenB < 0x80) idx + 2 else idx + 2 + (lenB and 0x7F)
                        der.copyOfRange(off, der.size)
                    }
                }
            } else {
                val comps = PemDerCodec.extractRsaPublicComponents(pem)
                bitCount = comps.modulusBe.size * 8
                val block = PemDerCodec.parsePem(pem)
                rawData = if (block.label == "RSA PUBLIC KEY") {
                    block.der
                } else {
                    // strip SPKI to RSAPublicKey inside BIT STRING
                    val spki = block.der
                    var idx = 2
                    while (idx + 2 < spki.size && spki[idx].toInt() != 0x03) idx++
                    val lenB = spki[idx + 1].toInt() and 0xFF
                    val off = if (lenB < 0x80) idx + 3 else idx + 3 + (lenB and 0x7F)
                    spki.copyOfRange(off, spki.size)
                }
            }
        } else {
            val comps = PemDerCodec.extractEcComponents(pem)
            bitCount = when (comps.curveName) {
                "secp256r1" -> 256
                "secp384r1" -> 384
                "secp521r1" -> 521
                else -> 256
            }
            rawData = if (isPrivate) {
                val dBe = comps.dBe ?: throw KNodeException("EC private key required", code = "ERR_CRYPTO_INVALID_KEY")
                byteArrayOf(0x04) + PemDerCodec.padLeft(comps.xBe, comps.coordSize) +
                    PemDerCodec.padLeft(comps.yBe, comps.coordSize) +
                    PemDerCodec.padLeft(dBe, comps.coordSize)
            } else {
                byteArrayOf(0x04) + PemDerCodec.padLeft(comps.xBe, comps.coordSize) +
                    PemDerCodec.padLeft(comps.yBe, comps.coordSize)
            }
        }

        val cfData = bytesToCfData(rawData)
        val attrs = createKeyAttrsDict(
            keyType = if (isRsa) kSecAttrKeyTypeRSA else kSecAttrKeyTypeECSECPrimeRandom,
            keyClass = if (isPrivate) kSecAttrKeyClassPrivate else kSecAttrKeyClassPublic,
            keyBits = bitCount,
            permanent = null
        )
        try {
            return memScoped {
                val errVar = alloc<CFErrorRefVar>()
                try {
                    SecKeyCreateWithData(cfData, attrs, errVar.ptr)
                        ?: throw KNodeException("SecKeyCreateWithData failed", code = "ERR_CRYPTO_INVALID_KEY")
                } finally {
                    errVar.value?.let { CFRelease(it) }
                }
            }
        } finally {
            CFRelease(cfData)
            CFRelease(attrs)
        }
    }

    private fun copyExternalRep(key: platform.Security.SecKeyRef): ByteArray = memScoped {
        val errVar = alloc<CFErrorRefVar>()
        val cfData = try {
            SecKeyCopyExternalRepresentation(key, errVar.ptr)
                ?: throw KNodeException("SecKeyCopyExternalRepresentation failed", code = "ERR_CRYPTO_KEYGEN")
        } finally {
            errVar.value?.let { CFRelease(it) }
        }
        try {
            cfDataToBytes(cfData)
        } finally {
            CFRelease(cfData)
        }
    }

    private fun sha512Bytes(input: ByteArray): ByteArray =
        createHash("sha512").update(KNodeBuffer.wrap(input)).digest().toByteArray()

    private fun createKeyAttrsDict(
        keyType: Any?,
        keyClass: Any?,
        keyBits: Int,
        permanent: Boolean?
    ): CFDictionaryRef = memScoped {
        val bitsVar = alloc<kotlinx.cinterop.IntVar>()
        bitsVar.value = keyBits
        val numRef: CFNumberRef? = CFNumberCreate(kCFAllocatorDefault, kCFNumberSInt32Type, bitsVar.ptr)
        val keys = mutableListOf<COpaquePointer?>()
        val vals = mutableListOf<COpaquePointer?>()
        keys.add(kSecAttrKeyType?.reinterpret())
        vals.add((keyType as? COpaquePointer) ?: kSecAttrKeyTypeRSA?.reinterpret())
        keys.add(kSecAttrKeySizeInBits?.reinterpret())
        vals.add(numRef?.reinterpret())
        if (keyClass != null) {
            keys.add(kSecAttrKeyClass?.reinterpret())
            vals.add(keyClass as? COpaquePointer)
        }
        if (permanent != null && !permanent) {
            keys.add(kSecAttrIsPermanent?.reinterpret())
            vals.add(kCFBooleanFalse?.reinterpret())
        }
        val kArr = allocArray<COpaquePointerVar>(keys.size)
        val vArr = allocArray<COpaquePointerVar>(vals.size)
        for (i in keys.indices) {
            kArr[i] = keys[i]
            vArr[i] = vals[i]
        }
        val dict = CFDictionaryCreate(
            kCFAllocatorDefault,
            kArr.reinterpret(),
            vArr.reinterpret(),
            keys.size.toLong(),
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        )!!
        if (numRef != null) CFRelease(numRef)
        dict
    }

    private fun secSignatureAlgorithm(digest: String, isRsa: Boolean): platform.Security.SecKeyAlgorithm {
        val norm = CryptoAlgorithmParser.normalizeDigest(digest)
        return if (isRsa) {
            when (norm) {
                "sha1" -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA1!!
                "sha256" -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256!!
                "sha384" -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA384!!
                "sha512" -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA512!!
                else -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256!!
            }
        } else {
            when (norm) {
                "sha1" -> kSecKeyAlgorithmECDSASignatureMessageX962SHA1!!
                "sha256" -> kSecKeyAlgorithmECDSASignatureMessageX962SHA256!!
                "sha384" -> kSecKeyAlgorithmECDSASignatureMessageX962SHA384!!
                "sha512" -> kSecKeyAlgorithmECDSASignatureMessageX962SHA512!!
                else -> kSecKeyAlgorithmECDSASignatureMessageX962SHA256!!
            }
        }
    }

    private fun bytesToCfData(bytes: ByteArray): CFDataRef {
        return bytes.usePinned { pinned ->
            CFDataCreate(
                kCFAllocatorDefault,
                if (bytes.isEmpty()) null else pinned.addressOf(0).reinterpret(),
                bytes.size.toLong()
            )!!
        }
    }

    private fun cfDataToBytes(data: CFDataRef): ByteArray {
        val len = CFDataGetLength(data).toInt()
        if (len <= 0) return ByteArray(0)
        val ptr = CFDataGetBytePtr(data) ?: return ByteArray(0)
        return ByteArray(len) { idx -> ptr[idx].toByte() }
    }

    private class AppleHash(
        private val algorithm: String,
        private val ctxState: ByteArray = ByteArray(256)
    ) : KNodeCryptoHash {
        private var finalized = false

        init {
            if (ctxState.all { it == 0.toByte() }) {
                ctxState.usePinned { pinned ->
                    when (algorithm) {
                        "md5" -> fnCCMd5Init(pinned.addressOf(0))
                        "sha1" -> fnCCSha1Init(pinned.addressOf(0))
                        "sha256" -> fnCCSha256Init(pinned.addressOf(0))
                        "sha384" -> fnCCSha384Init(pinned.addressOf(0))
                        "sha512" -> fnCCSha512Init(pinned.addressOf(0))
                        else -> throw KNodeException("Unsupported digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
                    }
                }
            }
        }

        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            if (bytes.isNotEmpty()) {
                ctxState.usePinned { cPin ->
                    bytes.usePinned { dPin ->
                        when (algorithm) {
                            "md5" -> fnCCMd5Update(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toUInt())
                            "sha1" -> fnCCSha1Update(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toUInt())
                            "sha256" -> fnCCSha256Update(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toUInt())
                            "sha384" -> fnCCSha384Update(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toUInt())
                            "sha512" -> fnCCSha512Update(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toUInt())
                        }
                    }
                }
            }
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            val outLen = when (algorithm) {
                "md5" -> 16
                "sha1" -> 20
                "sha256" -> 32
                "sha384" -> 48
                "sha512" -> 64
                else -> 32
            }
            val out = ByteArray(outLen)
            ctxState.usePinned { cPin ->
                out.usePinned { oPin ->
                    when (algorithm) {
                        "md5" -> fnCCMd5Final(oPin.addressOf(0), cPin.addressOf(0))
                        "sha1" -> fnCCSha1Final(oPin.addressOf(0), cPin.addressOf(0))
                        "sha256" -> fnCCSha256Final(oPin.addressOf(0), cPin.addressOf(0))
                        "sha384" -> fnCCSha384Final(oPin.addressOf(0), cPin.addressOf(0))
                        "sha512" -> fnCCSha512Final(oPin.addressOf(0), cPin.addressOf(0))
                    }
                }
            }
            return KNodeBuffer.wrap(out)
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)

        override fun copy(): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            return AppleHash(algorithm, ctxState.copyOf())
        }
    }

    private class AppleHmac(
        private val algorithm: String,
        key: ByteArray
    ) : KNodeCryptoHmac {
        private val ctxState = ByteArray(512)
        private var finalized = false

        init {
            val ccAlg = when (algorithm) {
                "sha1" -> 0u
                "md5" -> 1u
                "sha256" -> 2u
                "sha384" -> 3u
                "sha512" -> 4u
                else -> throw KNodeException("Unsupported HMAC '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
            }
            ctxState.usePinned { cPin ->
                key.usePinned { kPin ->
                    fnCCHmacInit(
                        cPin.addressOf(0),
                        ccAlg,
                        if (key.isEmpty()) null else kPin.addressOf(0),
                        key.size.toULong()
                    )
                }
            }
        }

        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            if (bytes.isNotEmpty()) {
                ctxState.usePinned { cPin ->
                    bytes.usePinned { dPin ->
                        fnCCHmacUpdate(cPin.addressOf(0), dPin.addressOf(0), bytes.size.toULong())
                    }
                }
            }
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            val outLen = when (algorithm) {
                "md5" -> 16
                "sha1" -> 20
                "sha256" -> 32
                "sha384" -> 48
                "sha512" -> 64
                else -> 32
            }
            val out = ByteArray(outLen)
            ctxState.usePinned { cPin ->
                out.usePinned { oPin ->
                    fnCCHmacFinal(cPin.addressOf(0), oPin.addressOf(0))
                }
            }
            return KNodeBuffer.wrap(out)
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)
    }

    private class AppleCipher(private val engine: AppleCipherEngine) : KNodeCryptoCipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoCipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
        override fun getAuthTag(): KNodeBuffer = engine.getAuthTag()
    }

    private class AppleDecipher(private val engine: AppleCipherEngine) : KNodeCryptoDecipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAuthTag(tag)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoDecipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
    }

    private class CryptorHolder(var ptr: COpaquePointer?)

    private class AppleCipherEngine(
        private val spec: CryptoAlgorithmParser.CipherSpec,
        private val encryptMode: Boolean,
        private val keyBytes: ByteArray,
        private val ivBytes: ByteArray,
        private val authTagLength: Int
    ) {
        private val cryptorHolder = CryptorHolder(null)
        @Suppress("unused")
        private val cleaner = createCleaner(cryptorHolder) { holder ->
            holder.ptr?.let { fnCCCryptorRelease(it) }
            holder.ptr = null
        }
        private var autoPadding = true
        private var aad: ByteArray? = null
        private var expectedAuthTag: ByteArray? = null
        private var generatedAuthTag: ByteArray? = null
        private var finalized = false
        private var ctrState: AesCounterStream? = null
        private var gcmState: GcmState? = null

        private class AesCounterStream(
            val ecbCryptor: COpaquePointer,
            val ctr: ByteArray,
            val keystreamBlock: ByteArray = ByteArray(16),
            var keystreamUsed: Int = 16
        )

        private class GcmState(
            val stream: AesCounterStream,
            val h: ByteArray,
            val j0: ByteArray,
            val ghashY: ByteArray,
            var aadLen: Long,
            var cipherLen: Long,
            val cipherRem: ByteArray,
            var cipherRemLen: Int
        )

        init {
            if (spec.family != "aes") {
                throw KNodeException("Cipher '${spec.canonicalName}' is not supported on Apple", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
            if ((spec.mode == "cbc" || spec.mode == "ctr") && ivBytes.size != 16) {
                throw KNodeException("Invalid initialization vector length ${ivBytes.size}", code = "ERR_CRYPTO_INVALID_IV")
            }
            if (spec.mode == "gcm" && ivBytes.isEmpty()) {
                throw KNodeException("Invalid initialization vector length 0", code = "ERR_CRYPTO_INVALID_IV")
            }
        }

        fun setAAD(buffer: KNodeBuffer) {
            if (cryptorHolder.ptr != null || finalized) {
                throw KNodeException("Cannot set AAD after update/final", code = "ERR_CRYPTO_INVALID_STATE")
            }
            aad = buffer.toByteArray()
        }

        fun setAuthTag(tag: KNodeBuffer) {
            if (encryptMode) throw KNodeException("setAuthTag only valid on decipher", code = "ERR_CRYPTO_INVALID_STATE")
            expectedAuthTag = tag.toByteArray()
        }

        fun setAutoPadding(autoPadding: Boolean) {
            this.autoPadding = autoPadding
        }

        fun update(data: KNodeBuffer): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            val raw = data.toByteArray()
            if (raw.isEmpty()) return KNodeBuffer.EMPTY
            if (spec.mode == "gcm") {
                val state = ensureGcmState()
                val out = counterXorStep(state.stream, raw) { ctr -> incrementBe(ctr, 12) }
                val authInput = if (encryptMode) out else raw
                feedGhashCipher(state, authInput)
                return KNodeBuffer.wrap(out)
            }
            if (spec.mode == "ctr") {
                val state = ensureCtrState()
                return KNodeBuffer.wrap(counterXorStep(state, raw) { ctr -> incrementBe(ctr, 0) })
            }
            val ref = ensureStreamCryptor()
            val out = ByteArray(raw.size + 16)
            return memScoped {
                val moved = alloc<ULongVar>()
                raw.usePinned { iPin ->
                    out.usePinned { oPin ->
                        val st = fnCCCryptorUpdate(ref, iPin.addressOf(0), raw.size.toULong(), oPin.addressOf(0), out.size.toULong(), moved.ptr)
                        if (st != 0) throw KNodeException("CCCryptorUpdate failed ($st)", code = "ERR_OSSL_BAD_DECRYPT")
                    }
                }
                val n = moved.value.toInt()
                if (n == 0) KNodeBuffer.EMPTY else KNodeBuffer.wrap(out.copyOf(n))
            }
        }

        fun final(): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            finalized = true
            if (spec.mode == "gcm") {
                return finalGcm()
            }
            if (spec.mode == "ctr") {
                releaseCryptor()
                return KNodeBuffer.EMPTY
            }
            val ref = ensureStreamCryptor()
            try {
                return memScoped {
                    val moved = alloc<ULongVar>()
                    val out = ByteArray(32)
                    out.usePinned { oPin ->
                        val st = fnCCCryptorFinal(ref, oPin.addressOf(0), out.size.toULong(), moved.ptr)
                        if (st != 0) throw KNodeException("CCCryptorFinal failed ($st)", code = "ERR_OSSL_BAD_DECRYPT")
                    }
                    val n = moved.value.toInt()
                    if (n == 0) KNodeBuffer.EMPTY else KNodeBuffer.wrap(out.copyOf(n))
                }
            } finally {
                releaseCryptor()
            }
        }

        private fun releaseCryptor() {
            ctrState = null
            gcmState = null
            cryptorHolder.ptr?.let { fnCCCryptorRelease(it) }
            cryptorHolder.ptr = null
        }

        private fun ensureStreamCryptor(): COpaquePointer {
            cryptorHolder.ptr?.let { return it }
            val ccOp = if (encryptMode) 0u else 1u // kCCEncrypt / kCCDecrypt
            val ccMode = when (spec.mode) {
                "ecb" -> 1u // kCCModeECB
                "cbc" -> 2u // kCCModeCBC
                else -> throw KNodeException("Unsupported mode ${spec.mode}", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            val ccPadding = if (!autoPadding) 0u else 1u // ccNoPadding / ccPKCS7Padding
            val ref = memScoped {
                val r = alloc<COpaquePointerVar>()
                val st = keyBytes.usePinned { kPin ->
                    ivBytes.usePinned { ivPin ->
                        fnCCCryptorCreateWithMode(
                            ccOp,
                            ccMode,
                            0u, // kCCAlgorithmAES
                            ccPadding,
                            if (spec.mode == "ecb" || ivBytes.isEmpty()) null else ivPin.addressOf(0),
                            kPin.addressOf(0),
                            keyBytes.size.toULong(),
                            null,
                            0u,
                            0,
                            0u,
                            r.ptr
                        )
                    }
                }
                if (st != 0) throw KNodeException("CCCryptorCreateWithMode failed ($st)", code = "ERR_CRYPTO_CIPHER")
                r.value!!
            }
            cryptorHolder.ptr = ref
            return ref
        }

        private fun createAesEcbEncryptCryptor(): COpaquePointer {
            val ecbRef = memScoped {
                val r = alloc<COpaquePointerVar>()
                val st = keyBytes.usePinned { kPin ->
                    fnCCCryptorCreateWithMode(
                        0u, // kCCEncrypt
                        1u, // kCCModeECB
                        0u, // kCCAlgorithmAES
                        0u, // ccNoPadding
                        null,
                        kPin.addressOf(0),
                        keyBytes.size.toULong(),
                        null,
                        0u,
                        0,
                        0u,
                        r.ptr
                    )
                }
                if (st != 0) throw KNodeException("CCCryptorCreateWithMode(ECB) failed ($st)", code = "ERR_CRYPTO_CIPHER")
                r.value!!
            }
            cryptorHolder.ptr = ecbRef
            return ecbRef
        }

        private fun ensureCtrState(): AesCounterStream {
            ctrState?.let { return it }
            val ecbRef = createAesEcbEncryptCryptor()
            val state = AesCounterStream(
                ecbCryptor = ecbRef,
                ctr = ivBytes.copyOf()
            )
            ctrState = state
            return state
        }

        private fun ensureGcmState(): GcmState {
            gcmState?.let { return it }
            val ecbRef = createAesEcbEncryptCryptor()
            val h = ecbEncryptBlock(ecbRef, ByteArray(16))
            val j0 = if (ivBytes.size == 12) {
                ByteArray(16).apply {
                    ivBytes.copyInto(this, 0)
                    this[15] = 1
                }
            } else {
                val ivY = ByteArray(16)
                feedGhashPadded(ivY, h, ivBytes)
                val lenBlock = ByteArray(16)
                writeLongBe(lenBlock, 8, ivBytes.size.toLong() * 8L)
                for (i in 0 until 16) ivY[i] = (ivY[i].toInt() xor lenBlock[i].toInt()).toByte()
                gf128Mul(ivY, h)
                ivY
            }
            val ctr = j0.copyOf()
            incrementBe(ctr, 12)
            val ghashY = ByteArray(16)
            val aadData = aad ?: ByteArray(0)
            if (aadData.isNotEmpty()) {
                feedGhashPadded(ghashY, h, aadData)
            }
            val state = GcmState(
                stream = AesCounterStream(
                    ecbCryptor = ecbRef,
                    ctr = ctr
                ),
                h = h,
                j0 = j0,
                ghashY = ghashY,
                aadLen = aadData.size.toLong(),
                cipherLen = 0L,
                cipherRem = ByteArray(16),
                cipherRemLen = 0
            )
            gcmState = state
            return state
        }

        private fun finalGcm(): KNodeBuffer {
            val state = ensureGcmState()
            try {
                if (state.cipherRemLen > 0) {
                    val padded = ByteArray(16)
                    state.cipherRem.copyInto(padded, 0, 0, state.cipherRemLen)
                    for (i in 0 until 16) state.ghashY[i] = (state.ghashY[i].toInt() xor padded[i].toInt()).toByte()
                    gf128Mul(state.ghashY, state.h)
                }
                val lenBlock = ByteArray(16)
                writeLongBe(lenBlock, 0, state.aadLen * 8L)
                writeLongBe(lenBlock, 8, state.cipherLen * 8L)
                for (i in 0 until 16) state.ghashY[i] = (state.ghashY[i].toInt() xor lenBlock[i].toInt()).toByte()
                gf128Mul(state.ghashY, state.h)

                val ek0 = ecbEncryptBlock(state.stream.ecbCryptor, state.j0)
                val fullTag = ByteArray(authTagLength) { i ->
                    (ek0[i].toInt() xor state.ghashY[i].toInt()).toByte()
                }

                if (encryptMode) {
                    generatedAuthTag = fullTag
                    return KNodeBuffer.EMPTY
                }
                val expected = expectedAuthTag
                    ?: throw KNodeException("Auth tag required for AES-GCM decryption", code = "ERR_CRYPTO_INVALID_STATE")
                var diff = expected.size xor fullTag.size
                for (i in 0 until minOf(expected.size, fullTag.size)) {
                    diff = diff or ((expected[i].toInt() and 0xFF) xor (fullTag[i].toInt() and 0xFF))
                }
                if (diff != 0) {
                    throw KNodeException("Unsupported state or unable to authenticate data", code = "ERR_OSSL_BAD_DECRYPT")
                }
                return KNodeBuffer.EMPTY
            } finally {
                gcmState = null
                releaseCryptor()
            }
        }

        private fun ecbEncryptBlock(ecbRef: COpaquePointer, block: ByteArray): ByteArray {
            val out = ByteArray(16)
            memScoped {
                val moved = alloc<ULongVar>()
                block.usePinned { bPin ->
                    out.usePinned { oPin ->
                        val rc = fnCCCryptorUpdate(ecbRef, bPin.addressOf(0), 16u, oPin.addressOf(0), 16u, moved.ptr)
                        if (rc != 0 || moved.value.toInt() != 16) {
                            throw KNodeException("CCCryptorUpdate AES-ECB block failed ($rc)", code = "ERR_CRYPTO_CIPHER")
                        }
                    }
                }
            }
            return out
        }

        private inline fun counterXorStep(
            stream: AesCounterStream,
            input: ByteArray,
            incrementCtr: (ByteArray) -> Unit
        ): ByteArray {
            val out = ByteArray(input.size)
            for (i in input.indices) {
                if (stream.keystreamUsed == 16) {
                    val ks = ecbEncryptBlock(stream.ecbCryptor, stream.ctr)
                    ks.copyInto(stream.keystreamBlock)
                    incrementCtr(stream.ctr)
                    stream.keystreamUsed = 0
                }
                out[i] = (input[i].toInt() xor stream.keystreamBlock[stream.keystreamUsed].toInt()).toByte()
                stream.keystreamUsed++
            }
            return out
        }

        private fun feedGhashCipher(state: GcmState, data: ByteArray) {
            state.cipherLen += data.size.toLong()
            var offset = 0
            if (state.cipherRemLen > 0) {
                val need = minOf(16 - state.cipherRemLen, data.size)
                data.copyInto(state.cipherRem, state.cipherRemLen, 0, need)
                state.cipherRemLen += need
                offset += need
                if (state.cipherRemLen == 16) {
                    for (i in 0 until 16) state.ghashY[i] = (state.ghashY[i].toInt() xor state.cipherRem[i].toInt()).toByte()
                    gf128Mul(state.ghashY, state.h)
                    state.cipherRemLen = 0
                }
            }
            while (offset + 16 <= data.size) {
                for (i in 0 until 16) state.ghashY[i] = (state.ghashY[i].toInt() xor data[offset + i].toInt()).toByte()
                gf128Mul(state.ghashY, state.h)
                offset += 16
            }
            if (offset < data.size) {
                val rem = data.size - offset
                data.copyInto(state.cipherRem, 0, offset, data.size)
                state.cipherRemLen = rem
            }
        }

        private fun feedGhashPadded(y: ByteArray, h: ByteArray, src: ByteArray) {
            var off = 0
            val block = ByteArray(16)
            while (off < src.size) {
                val take = minOf(16, src.size - off)
                block.fill(0)
                src.copyInto(block, 0, off, off + take)
                for (i in 0 until 16) y[i] = (y[i].toInt() xor block[i].toInt()).toByte()
                gf128Mul(y, h)
                off += 16
            }
        }

        private fun incrementBe(counter: ByteArray, startIdx: Int) {
            for (i in 15 downTo startIdx) {
                val next = (counter[i].toInt() and 0xFF) + 1
                counter[i] = next.toByte()
                if ((next and 0x100) == 0) break
            }
        }

        private fun gf128Mul(x: ByteArray, y: ByteArray) {
            val xHi = readULongBe(x, 0)
            val xLo = readULongBe(x, 8)
            var vHi = readULongBe(y, 0)
            var vLo = readULongBe(y, 8)
            var zHi = 0uL
            var zLo = 0uL
            for (i in 0 until 64) {
                val xBit = (xHi shr (63 - i)) and 1uL
                val mask = 0uL - xBit
                zHi = zHi xor (vHi and mask)
                zLo = zLo xor (vLo and mask)
                val lsbMask = 0uL - (vLo and 1uL)
                val carry = vHi and 1uL
                vLo = (vLo shr 1) or (carry shl 63)
                vHi = (vHi shr 1) xor (0xE100000000000000uL and lsbMask)
            }
            for (i in 0 until 64) {
                val xBit = (xLo shr (63 - i)) and 1uL
                val mask = 0uL - xBit
                zHi = zHi xor (vHi and mask)
                zLo = zLo xor (vLo and mask)
                val lsbMask = 0uL - (vLo and 1uL)
                val carry = vHi and 1uL
                vLo = (vLo shr 1) or (carry shl 63)
                vHi = (vHi shr 1) xor (0xE100000000000000uL and lsbMask)
            }
            writeULongBe(x, 0, zHi)
            writeULongBe(x, 8, zLo)
        }

        private fun readULongBe(src: ByteArray, offset: Int): ULong {
            var acc = 0uL
            for (i in 0 until 8) {
                acc = (acc shl 8) or (src[offset + i].toULong() and 0xFFuL)
            }
            return acc
        }

        private fun writeULongBe(dst: ByteArray, offset: Int, v: ULong) {
            for (i in 0 until 8) {
                dst[offset + i] = ((v shr ((7 - i) * 8)) and 0xFFuL).toByte()
            }
        }

        private fun writeLongBe(dst: ByteArray, offset: Int, v: Long) {
            for (i in 0 until 8) {
                dst[offset + i] = ((v ushr ((7 - i) * 8)) and 0xFFL).toByte()
            }
        }

        fun getAuthTag(): KNodeBuffer {
            if (!encryptMode || !finalized) {
                throw KNodeException("Invalid state for getAuthTag()", code = "ERR_CRYPTO_INVALID_STATE")
            }
            return KNodeBuffer.wrap(
                generatedAuthTag ?: throw KNodeException("No auth tag available", code = "ERR_CRYPTO_INVALID_STATE")
            )
        }
    }

    private val libSystem by lazy {
            AppleDynamicLibraryLoader.openLibrary("/usr/lib/libSystem.B.dylib")
        }

        private fun ccSym(name: String): COpaquePointer =
            AppleDynamicLibraryLoader.findSymbol(libSystem, name)
                ?: throw KNodeSystemException(code = "ENOSYS", errno = -78, syscall = name, message = "Missing CommonCrypto symbol $name")

        private val fnCCMd5Init: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CC_MD5_Init").reinterpret() }
        private val fnCCMd5Update: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { ccSym("CC_MD5_Update").reinterpret() }
        private val fnCCMd5Final: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { ccSym("CC_MD5_Final").reinterpret() }

        private val fnCCSha1Init: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA1_Init").reinterpret() }
        private val fnCCSha1Update: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { ccSym("CC_SHA1_Update").reinterpret() }
        private val fnCCSha1Final: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA1_Final").reinterpret() }

        private val fnCCSha256Init: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA256_Init").reinterpret() }
        private val fnCCSha256Update: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { ccSym("CC_SHA256_Update").reinterpret() }
        private val fnCCSha256Final: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA256_Final").reinterpret() }

        private val fnCCSha384Init: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA384_Init").reinterpret() }
        private val fnCCSha384Update: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { ccSym("CC_SHA384_Update").reinterpret() }
        private val fnCCSha384Final: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA384_Final").reinterpret() }

        private val fnCCSha512Init: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA512_Init").reinterpret() }
        private val fnCCSha512Update: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { ccSym("CC_SHA512_Update").reinterpret() }
        private val fnCCSha512Final: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { ccSym("CC_SHA512_Final").reinterpret() }

        private val fnCCHmacInit: CPointer<CFunction<(COpaquePointer, UInt, COpaquePointer?, ULong) -> Unit>> by lazy { ccSym("CCHmacInit").reinterpret() }
        private val fnCCHmacUpdate: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong) -> Unit>> by lazy { ccSym("CCHmacUpdate").reinterpret() }
        private val fnCCHmacFinal: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Unit>> by lazy { ccSym("CCHmacFinal").reinterpret() }

        private val fnCCKeyDerivationPBKDF: CPointer<
            CFunction<(UInt, COpaquePointer?, ULong, COpaquePointer?, ULong, UInt, UInt, COpaquePointer, ULong) -> Int>
        > by lazy { ccSym("CCKeyDerivationPBKDF").reinterpret() }

        private val fnCCCrypt: CPointer<
            CFunction<(UInt, UInt, UInt, COpaquePointer, ULong, COpaquePointer?, COpaquePointer, ULong, COpaquePointer, ULong, CPointer<ULongVar>) -> Int>
        > by lazy { ccSym("CCCrypt").reinterpret() }

        private val fnCCCryptorCreateWithMode: CPointer<
            CFunction<(UInt, UInt, UInt, UInt, COpaquePointer?, COpaquePointer, ULong, COpaquePointer?, ULong, Int, UInt, CPointer<COpaquePointerVar>) -> Int>
        > by lazy { ccSym("CCCryptorCreateWithMode").reinterpret() }

        private val fnCCCryptorUpdate: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, ULong, COpaquePointer, ULong, CPointer<ULongVar>) -> Int>
        > by lazy { ccSym("CCCryptorUpdate").reinterpret() }

        private val fnCCCryptorFinal: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, ULong, CPointer<ULongVar>) -> Int>
        > by lazy { ccSym("CCCryptorFinal").reinterpret() }

        private val fnCCCryptorRelease: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { ccSym("CCCryptorRelease").reinterpret() }
}
