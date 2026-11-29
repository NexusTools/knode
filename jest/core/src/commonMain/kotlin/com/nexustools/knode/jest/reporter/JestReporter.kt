package com.nexustools.knode.jest.reporter

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestTestCase
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome

/**
 * Lifecycle listener contract implemented by Jest output reporters.
 */
interface JestReporter {
    fun onRunStart(totalSuites: Int, totalTests: Int, config: JestRunConfig) {}

    fun onSuiteStart(suite: JestSuiteNode) {}

    fun onTestStart(test: JestTestCase) {}

    fun onTestComplete(outcome: JestTestOutcome) {}

    fun onSuiteComplete(suite: JestSuiteNode, outcomes: List<JestTestOutcome>) {}

    fun onRunComplete(report: JestRunReport) {}
}
