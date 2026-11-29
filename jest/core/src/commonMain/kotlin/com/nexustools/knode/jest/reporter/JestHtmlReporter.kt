package com.nexustools.knode.jest.reporter

import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage

/**
 * Generates a self-contained interactive HTML test report with status filtering and failure diffs.
 */
class JestHtmlReporter(
    private val outputFile: String = "build/reports/kjest/index.html"
) : JestReporter {
    var lastHtml: String = ""
        private set

    override fun onRunComplete(report: JestRunReport) {
        val html = renderHtml(report)
        lastHtml = html
        PlatformSnapshotStorage.writeText(outputFile, html)
    }

    fun renderHtml(report: JestRunReport): String {
        val rows = buildString {
            for (o in report.outcomes) {
                val statusClass = o.status.name.lowercase()
                val msg = o.failureMessage ?: o.error?.message ?: ""
                append("<tr class=\"test-row ").append(statusClass).append("\" data-status=\"").append(statusClass).append("\">")
                append("<td><span class=\"badge ").append(statusClass).append("\">").append(o.status.name).append("</span></td>")
                append("<td>").append(escapeHtml(o.fullName)).append("</td>")
                append("<td>").append(o.durationMs.toLong()).append(" ms</td>")
                append("<td>")
                if (msg.isNotBlank()) {
                    append("<pre class=\"err\">").append(escapeHtml(msg)).append("</pre>")
                }
                append("</td>")
                append("</tr>\n")
            }
        }
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <title>knode:jest Report</title>
              <style>
                body { font-family: system-ui, -apple-system, sans-serif; margin: 24px; background: #0f172a; color: #e2e8f0; }
                .cards { display: flex; gap: 12px; margin-bottom: 18px; flex-wrap: wrap; }
                .card { background: #1e293b; border-radius: 8px; padding: 12px 18px; min-width: 110px; }
                .card .num { font-size: 24px; font-weight: 700; }
                .controls { margin-bottom: 14px; display: flex; gap: 8px; }
                button { background: #334155; color: #f8fafc; border: 0; border-radius: 6px; padding: 6px 12px; cursor: pointer; }
                button:hover { background: #475569; }
                table { width: 100%; border-collapse: collapse; background: #1e293b; border-radius: 8px; overflow: hidden; }
                th, td { padding: 10px 12px; border-bottom: 1px solid #334155; text-align: left; vertical-align: top; }
                .badge { padding: 2px 8px; border-radius: 4px; font-size: 12px; font-weight: 700; }
                .badge.passed { background: #166534; color: #bbf7d0; }
                .badge.failed { background: #991b1b; color: #fecaca; }
                .badge.skipped { background: #854d0e; color: #fef08a; }
                .badge.todo { background: #6b21a8; color: #e9d5ff; }
                .err { margin: 0; white-space: pre-wrap; color: #fca5a5; font-size: 12px; }
              </style>
            </head>
            <body>
              <h1>knode:jest Execution Report</h1>
              <div class="cards">
                <div class="card"><div>Total</div><div class="num">${report.totalCount}</div></div>
                <div class="card"><div>Passed</div><div class="num">${report.passedCount}</div></div>
                <div class="card"><div>Failed</div><div class="num">${report.failedCount}</div></div>
                <div class="card"><div>Skipped</div><div class="num">${report.skippedCount}</div></div>
                <div class="card"><div>Todo</div><div class="num">${report.todoCount}</div></div>
                <div class="card"><div>Duration</div><div class="num">${report.durationMs.toLong()} ms</div></div>
              </div>
              <div class="controls">
                <button onclick="filterRows('all')">All</button>
                <button onclick="filterRows('passed')">Passed</button>
                <button onclick="filterRows('failed')">Failed</button>
                <button onclick="filterRows('skipped')">Skipped</button>
                <button onclick="filterRows('todo')">Todo</button>
              </div>
              <table>
                <thead><tr><th>Status</th><th>Test</th><th>Duration</th><th>Details</th></tr></thead>
                <tbody>
                  $rows
                </tbody>
              </table>
              <script>
                function filterRows(status) {
                  document.querySelectorAll('.test-row').forEach(function(r) {
                    r.style.display = (status === 'all' || r.dataset.status === status) ? '' : 'none';
                  });
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun escapeHtml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
