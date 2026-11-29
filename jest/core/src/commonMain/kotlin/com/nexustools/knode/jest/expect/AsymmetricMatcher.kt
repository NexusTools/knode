package com.nexustools.knode.jest.expect

/**
 * Asymmetric matcher contract evaluated recursively inside `toEqual`, `toStrictEqual`,
 * `toMatchObject`, `toContainEqual`, and mock call argument assertions.
 */
interface AsymmetricMatcher {
    val negated: Boolean
    fun asymmetricMatch(other: Any?): Boolean
    fun describe(): String
}
