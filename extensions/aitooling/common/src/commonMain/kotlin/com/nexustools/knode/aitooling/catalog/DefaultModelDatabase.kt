package com.nexustools.knode.aitooling.catalog

/**
 * Dynamic view of fallback model databases registered by active provider modules.
 */
val defaultModelDatabase: Map<String, List<ModelInfo>>
    get() = ModelCatalog.allRegisteredModels()
