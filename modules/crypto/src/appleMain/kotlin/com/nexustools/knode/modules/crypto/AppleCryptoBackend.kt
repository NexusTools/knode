@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.apple.AppleSecureRandom
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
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

internal actual fun createPlatformCryptoModule(): KNodeCryptoModule =
    BasePlatformCryptoModule(AppleCryptoBackend())

internal class AppleCryptoBackend : CryptoBackend {
    override fun getHashes(): List<String> =
        listOf("md5", "sha1", "sha256", "sha384", "sha512")

    override fun getCiphers(): List<String> = listOf(
        "aes-128-cbc", "aes-192-cbc", "aes-256-cbc",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
        "aes-128-ecb", "aes-192-ecb", "aes-256-ecb"
    )

    override fun createHash(algorithm: String): KNodeCryptoHash {
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return AppleHash(norm)
    }

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return AppleHmac(norm, key.toByteArray())
    }

    override fun createCipheriv(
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

    override fun createDecipheriv(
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

    override fun randomBytes(size: Int): KNodeBuffer =
        KNodeBuffer.from(AppleSecureRandom.nextBytes(size))

    override fun pbkdf2Sync(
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
        val out = ByteArray(keylen)
        val rc = pwd.usePinned { pPin ->
            slt.usePinned { sPin ->
                out.usePinned { oPin ->
                    fnCCKeyDerivationPBKDF(
                        2u, // kCCPBKDF2
                        if (pwd.isEmpty()) null else pPin.addressOf(0),
                        pwd.size.toULong(),
                        if (slt.isEmpty()) null else sPin.addressOf(0),
                        slt.size.toULong(),
                        prf,
                        iterations.toUInt(),
                        oPin.addressOf(0),
                        keylen.toULong()
                    )
                }
            }
        }
        if (rc != 0) {
            throw KNodeException("CCKeyDerivationPBKDF failed ($rc)", code = "ERR_CRYPTO_PBKDF2")
        }
        return KNodeBuffer.from(out)
    }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        val isRsa = PemDerCodec.isRsaPem(privateKeyPem)
        val secKey = importSecKey(privateKeyPem, isPrivate = true, isRsa = isRsa)
        try {
            val sigAlg = secSignatureAlgorithm(algorithm ?: "sha256", isRsa)
            val dataCf = bytesToCfData(data.toByteArray())
            try {
                return memScoped {
                    val errVar = alloc<CFErrorRefVar>()
                    val sigData = SecKeyCreateSignature(secKey, sigAlg, dataCf, errVar.ptr)
                        ?: throw KNodeException("SecKeyCreateSignature failed", code = "ERR_CRYPTO_SIGN")
                    try {
                        KNodeBuffer.from(cfDataToBytes(sigData))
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

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean {
        val isRsa = PemDerCodec.isRsaPem(publicKeyPem)
        val secKey = importSecKey(publicKeyPem, isPrivate = false, isRsa = isRsa)
        try {
            val sigAlg = secSignatureAlgorithm(algorithm ?: "sha256", isRsa)
            val dataCf = bytesToCfData(data.toByteArray())
            val sigCf = bytesToCfData(signature.toByteArray())
            return memScoped {
                val errVar = alloc<CFErrorRefVar>()
                SecKeyVerifySignature(secKey, sigAlg, dataCf, sigCf, errVar.ptr)
            }.also {
                CFRelease(dataCf)
                CFRelease(sigCf)
            }
        } finally {
            CFRelease(secKey)
        }
    }

    override fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        val normType = type.trim().lowercase()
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
                SecKeyCreateRandomKey(attrs, errVar.ptr)
                    ?: throw KNodeException("SecKeyCreateRandomKey failed", code = "ERR_CRYPTO_KEYGEN")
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

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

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
                SecKeyCreateWithData(cfData, attrs, errVar.ptr)
                    ?: throw KNodeException("SecKeyCreateWithData failed", code = "ERR_CRYPTO_INVALID_KEY")
            }
        } finally {
            CFRelease(cfData)
            CFRelease(attrs)
        }
    }

    private fun copyExternalRep(key: platform.Security.SecKeyRef): ByteArray = memScoped {
        val errVar = alloc<CFErrorRefVar>()
        val cfData = SecKeyCopyExternalRepresentation(key, errVar.ptr)
            ?: throw KNodeException("SecKeyCopyExternalRepresentation failed", code = "ERR_CRYPTO_KEYGEN")
        try {
            cfDataToBytes(cfData)
        } finally {
            CFRelease(cfData)
        }
    }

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
            return KNodeBuffer.from(out)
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
            return KNodeBuffer.from(out)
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

    private class AppleCipherEngine(
        private val spec: CryptoAlgorithmParser.CipherSpec,
        private val encryptMode: Boolean,
        private val keyBytes: ByteArray,
        private val ivBytes: ByteArray,
        private val authTagLength: Int
    ) {
        private var autoPadding = true
        private var aad: ByteArray? = null
        private var expectedAuthTag: ByteArray? = null
        private var generatedAuthTag: ByteArray? = null
        private var finalized = false
        private val chunks = mutableListOf<ByteArray>()

        init {
            if (spec.family != "aes") {
                throw KNodeException("Cipher '${spec.canonicalName}' is not supported on Apple", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
        }

        fun setAAD(buffer: KNodeBuffer) {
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
            if (data.length > 0) chunks.add(data.toByteArray())
            return KNodeBuffer.EMPTY
        }

        fun final(): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            finalized = true
            val total = chunks.sumOf { it.size }
            val input = ByteArray(total)
            var off = 0
            for (c in chunks) {
                c.copyInto(input, off)
                off += c.size
            }
            chunks.clear()

            if (spec.mode == "gcm") {
                return KNodeBuffer.from(runAesGcm(input))
            }

            val ccOp = if (encryptMode) 0u else 1u // kCCEncrypt / kCCDecrypt
            val ccMode = when (spec.mode) {
                "ecb" -> 1u // kCCModeECB
                "cbc" -> 2u // kCCModeCBC
                "ctr" -> 11u // kCCModeCTR
                else -> throw KNodeException("Unsupported mode ${spec.mode}", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            val ccPadding = if (spec.mode == "ctr" || !autoPadding) 0u else 1u // ccNoPadding / ccPKCS7Padding
            val refVar = memScoped {
                val r = alloc<COpaquePointerVar>()
                val st = keyBytes.usePinned { kPin ->
                    ivBytes.usePinned { ivPin ->
                        fnCCCryptorCreateWithMode(
                            ccOp,
                            ccMode,
                            0u, // kCCAlgorithmAES
                            ccPadding,
                            if (spec.mode == "ecb") null else ivPin.addressOf(0),
                            kPin.addressOf(0),
                            keyBytes.size.toULong(),
                            null,
                            0u,
                            0,
                            if (spec.mode == "ctr") 2u else 0u, // kCCModeOptionCTR_BE
                            r.ptr
                        )
                    }
                }
                if (st != 0) throw KNodeException("CCCryptorCreateWithMode failed ($st)", code = "ERR_CRYPTO_CIPHER")
                r.value!!
            }
            try {
                return memScoped {
                    val moved1 = alloc<ULongVar>()
                    val moved2 = alloc<ULongVar>()
                    val part1 = ByteArray(input.size + 16)
                    var part1Len = 0
                    if (input.isNotEmpty()) {
                        input.usePinned { iPin ->
                            part1.usePinned { p1Pin ->
                                val s1 = fnCCCryptorUpdate(refVar, iPin.addressOf(0), input.size.toULong(), p1Pin.addressOf(0), part1.size.toULong(), moved1.ptr)
                                if (s1 != 0) throw KNodeException("CCCryptorUpdate failed ($s1)", code = "ERR_OSSL_BAD_DECRYPT")
                                part1Len = moved1.value.toInt()
                            }
                        }
                    }
                    val part2 = ByteArray(32)
                    part2.usePinned { p2Pin ->
                        val s2 = fnCCCryptorFinal(refVar, p2Pin.addressOf(0), part2.size.toULong(), moved2.ptr)
                        if (s2 != 0) throw KNodeException("CCCryptorFinal failed ($s2)", code = "ERR_OSSL_BAD_DECRYPT")
                    }
                    val part2Len = moved2.value.toInt()
                    val combined = ByteArray(part1Len + part2Len)
                    part1.copyInto(combined, 0, 0, part1Len)
                    part2.copyInto(combined, part1Len, 0, part2Len)
                    KNodeBuffer.from(combined)
                }
            } finally {
                fnCCCryptorRelease(refVar)
            }
        }

        private fun runAesGcm(input: ByteArray): ByteArray {
            // NIST SP 800-38D AES-GCM backed by Apple CommonCrypto AES-ECB block primitive
            val h = aesEcbBlock(ByteArray(16))
            val j0 = if (ivBytes.size == 12) {
                ByteArray(16).apply {
                    ivBytes.copyInto(this, 0)
                    this[15] = 1
                }
            } else {
                ghash(h, ByteArray(0), ivBytes)
            }
            val incCtr = j0.copyOf()
            incrementLast32Be(incCtr)

            val output = gctr(incCtr, input)
            val cipherForTag = if (encryptMode) output else input
            val s = ghash(h, aad ?: ByteArray(0), cipherForTag)
            val fullTag = gctr(j0, s).copyOf(authTagLength)

            if (encryptMode) {
                generatedAuthTag = fullTag
                return output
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
            return output
        }

        private fun aesEcbBlock(block: ByteArray): ByteArray {
            val out = ByteArray(16)
            memScoped {
                val moved = alloc<ULongVar>()
                keyBytes.usePinned { kPin ->
                    block.usePinned { bPin ->
                        out.usePinned { oPin ->
                            val rc = fnCCCrypt(
                                0u, // kCCEncrypt
                                0u, // kCCAlgorithmAES
                                2u, // kCCOptionECBMode (no padding)
                                kPin.addressOf(0),
                                keyBytes.size.toULong(),
                                null,
                                bPin.addressOf(0),
                                16u,
                                oPin.addressOf(0),
                                16u,
                                moved.ptr
                            )
                            if (rc != 0) throw KNodeException("CCCrypt AES block failed ($rc)", code = "ERR_CRYPTO_CIPHER")
                        }
                    }
                }
            }
            return out
        }

        private fun gctr(icb: ByteArray, input: ByteArray): ByteArray {
            if (input.isEmpty()) return ByteArray(0)
            val out = ByteArray(input.size)
            val cb = icb.copyOf()
            var offset = 0
            while (offset < input.size) {
                val ks = aesEcbBlock(cb)
                val take = minOf(16, input.size - offset)
                for (i in 0 until take) {
                    out[offset + i] = (input[offset + i].toInt() xor ks[i].toInt()).toByte()
                }
                offset += take
                incrementLast32Be(cb)
            }
            return out
        }

        private fun incrementLast32Be(counter: ByteArray) {
            for (i in 15 downTo 12) {
                val next = (counter[i].toInt() and 0xFF) + 1
                counter[i] = next.toByte()
                if ((next and 0x100) == 0) break
            }
        }

        private fun ghash(h: ByteArray, aadData: ByteArray, cipherData: ByteArray): ByteArray {
            val y = ByteArray(16)
            fun processPadded(src: ByteArray) {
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
            processPadded(aadData)
            processPadded(cipherData)
            val lenBlock = ByteArray(16)
            writeLongBe(lenBlock, 0, aadData.size.toLong() * 8L)
            writeLongBe(lenBlock, 8, cipherData.size.toLong() * 8L)
            for (i in 0 until 16) y[i] = (y[i].toInt() xor lenBlock[i].toInt()).toByte()
            gf128Mul(y, h)
            return y
        }

        private fun gf128Mul(x: ByteArray, y: ByteArray) {
            val v = y.copyOf()
            val z = ByteArray(16)
            for (i in 0 until 128) {
                val xBit = ((x[i ushr 3].toInt() ushr (7 - (i and 7))) and 1) != 0
                if (xBit) {
                    for (j in 0 until 16) z[j] = (z[j].toInt() xor v[j].toInt()).toByte()
                }
                val lsb = (v[15].toInt() and 1) != 0
                for (j in 15 downTo 1) {
                    val b = (v[j].toInt() and 0xFF) ushr 1
                    val carry = (v[j - 1].toInt() and 1) shl 7
                    v[j] = (b or carry).toByte()
                }
                v[0] = ((v[0].toInt() and 0xFF) ushr 1).toByte()
                if (lsb) v[0] = (v[0].toInt() xor 0xE1).toByte()
            }
            z.copyInto(x)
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
            return KNodeBuffer.from(
                generatedAuthTag ?: throw KNodeException("No auth tag available", code = "ERR_CRYPTO_INVALID_STATE")
            )
        }
    }

    private companion object {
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
}
