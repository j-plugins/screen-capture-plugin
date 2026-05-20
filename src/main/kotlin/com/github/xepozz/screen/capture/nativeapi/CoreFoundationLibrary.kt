package com.github.xepozz.screen.capture.nativeapi

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * Subset of CoreFoundation needed to walk the CFArray/CFDictionary returned by
 * `CGWindowListCopyWindowInfo` and to extract image bytes from CFData.
 *
 * CFIndex is mapped to Java `long` (8 bytes on 64-bit macOS).
 */
interface CoreFoundationLibrary : Library {

    fun CFArrayGetCount(array: Pointer): Long
    fun CFArrayGetValueAtIndex(array: Pointer, index: Long): Pointer?

    fun CFDictionaryGetValue(dict: Pointer, key: Pointer): Pointer?

    /** Creates a CFStringRef from a NUL-terminated C string. Caller must CFRelease. */
    fun CFStringCreateWithCString(allocator: Pointer?, cStr: String, encoding: Int): Pointer

    fun CFStringGetCString(theString: Pointer, buffer: Pointer, bufferSize: Long, encoding: Int): Boolean
    fun CFStringGetLength(theString: Pointer): Long
    fun CFStringGetMaximumSizeForEncoding(length: Long, encoding: Int): Long

    fun CFNumberGetValue(number: Pointer, theType: Int, valuePtr: Pointer): Boolean

    fun CFDataGetBytePtr(data: Pointer): Pointer
    fun CFDataGetLength(data: Pointer): Long

    fun CFRelease(cf: Pointer?)

    companion object {
        @JvmStatic
        val INSTANCE: CoreFoundationLibrary by lazy {
            Native.load("CoreFoundation", CoreFoundationLibrary::class.java)
        }
    }
}

object CFStringEncoding {
    const val UTF8: Int = 0x08000100
}

object CFNumberType {
    const val SINT32: Int = 3
    const val SINT64: Int = 4
    const val FLOAT64: Int = 6
    const val DOUBLE: Int = 13
    const val CGFLOAT: Int = 16
}
