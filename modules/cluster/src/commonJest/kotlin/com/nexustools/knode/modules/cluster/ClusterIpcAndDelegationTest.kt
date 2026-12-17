package com.nexustools.knode.modules.cluster

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("ClusterIpcAndDelegation")
val clusterIpcAndDelegationSuite = jestSuite("ClusterIpcAndDelegation") {
    describe("ClusterIpcAndDelegation") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("jsDelegatingClusterRejectsSelfDelegationAndWorkerRequiresRealChannel") {
            if (!KNodeCluster.isNativeBackend()) {
                var unregisteredErr: Throwable? = null
                try {
                    KNodeCluster.isPrimary
                } catch (err: Throwable) {
                    unregisteredErr = err
                }
                expect(unregisteredErr is KNodeUnsupportedCapabilityException).toBe(true)

                KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
                var selfDelegationErr: Throwable? = null
                try {
                    KNodeCluster.isPrimary
                } catch (err: Throwable) {
                    selfDelegationErr = err
                }
                expect(selfDelegationErr is KNodeUnsupportedCapabilityException).toBe(true)
                return@it
            }

            val savedWorker = KNodeProcess.env["KNODE_CLUSTER_WORKER"]
            val savedUnique = KNodeProcess.env["NODE_UNIQUE_ID"]
            try {
                KNodeProcess.env["KNODE_CLUSTER_WORKER"] = "1"
                KNodeProcess.env["NODE_UNIQUE_ID"] = "12"
                expect(KNodeCluster.isWorker).toBe(true)
                expect(KNodeCluster.isPrimary).toBe(false)
                val selfWorker = KNodeCluster.worker
                expect(selfWorker).toBeNotNull()
                expect(selfWorker!!.id).toBe(12)
                expect(selfWorker.isConnected()).toBe(false)

                var sendErr: KNodeException? = null
                try {
                    selfWorker.send("no-os-channel")
                } catch (err: KNodeException) {
                    sendErr = err
                }
                expect(sendErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
            } finally {
                if (savedWorker == null) KNodeProcess.env.remove("KNODE_CLUSTER_WORKER")
                else KNodeProcess.env["KNODE_CLUSTER_WORKER"] = savedWorker
                if (savedUnique == null) KNodeProcess.env.remove("NODE_UNIQUE_ID")
                else KNodeProcess.env["NODE_UNIQUE_ID"] = savedUnique
                // Ensure cached worker self handle is cleared once back in primary mode
                expect(KNodeCluster.worker).toBeNull()
            }
        }
    }
}
