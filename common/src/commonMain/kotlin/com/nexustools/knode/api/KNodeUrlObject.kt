package com.nexustools.knode.api

/**
 * WHATWG `URL` object contract exposed by `url.parseUrl` and `url.pathToFileURL`.
 */
interface KNodeUrlObject {
    var href: String
    val origin: String
    var protocol: String
    var username: String
    var password: String
    var host: String
    var hostname: String
    var port: String
    var pathname: String
    var search: String
    val searchParams: KNodeUrlSearchParams
    var hash: String
}
