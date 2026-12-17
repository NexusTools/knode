package com.nexustools.knode.runtime

/**
 * Marks low-level native OS interop APIs (raw C-interop pointers, `HMODULE`, `NSData`,
 * `CFDataRef`, `dispatch_data_t`) intended exclusively for internal KNode backends,
 * built-in modules, and first-party extensions.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Internal KNode native interop SPI exposing raw OS/C-interop handles. Opt in only inside KNode modules/extensions."
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR
)
annotation class KNodeInternalNativeSpi
