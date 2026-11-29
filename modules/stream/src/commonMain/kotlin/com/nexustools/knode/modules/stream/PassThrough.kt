package com.nexustools.knode.modules.stream

import com.nexustools.knode.model.KNodeStreamOptions

/**
 * Pass-through [Transform] stream forwarding written bytes directly to its readable side.
 */
class PassThrough(
    options: KNodeStreamOptions = KNodeStreamOptions()
) : Transform(options)
