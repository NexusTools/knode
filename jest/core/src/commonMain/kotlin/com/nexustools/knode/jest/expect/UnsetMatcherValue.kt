package com.nexustools.knode.jest.expect

/**
 * Sentinel representing an omitted / undefined argument or property value in Jest matchers.
 */
object UnsetMatcherValue {
    override fun toString(): String = "undefined"
}
