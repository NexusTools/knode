package com.nexustools.knode.idea.ui

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeTargetBackend
import com.nexustools.knode.idea.service.KNodeProjectManagerService
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Frame
import java.io.File
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JDialog
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JTextField

/**
 * Modal Swing dialog enabling developers to add/remove KNode target backends, built-in Node.js modules,
 * `lazyLoadModules`, and first-party extensions on an existing project directory.
 */
open class KNodeManageTargetsDialog(
    owner: Frame? = null,
    private val projectDir: File,
    private val service: KNodeProjectManagerService = KNodeProjectManagerService()
) : JDialog(owner, "Manage KNode Targets & Extensions", true) {
    private val inspection = service.inspectProject(projectDir)
    private val targetsPanel = KNodeTargetCheckboxPanel(
        initialSelection = inspection.backends.ifEmpty { KNodeTargetBackend.serverDefaults() }
    )
    private val extensionsPanel = KNodeExtensionCheckboxPanel(
        initialSelection = inspection.extensions,
        initialTargets = inspection.backends.ifEmpty { KNodeTargetBackend.serverDefaults() }
    )
    private val modulesField = JTextField(inspection.modules.sorted().joinToString(", "))
    private val lazyLoadCheckBox = JCheckBox(
        "Lazy-load dynamic kmod shared libraries on require() (NJS mode)",
        inspection.lazyLoadModules
    )
    var applied: Boolean = false
        protected set

    init {
        layout = BorderLayout(8, 8)
        targetsPanel.setOnSelectionChanged { targets ->
            extensionsPanel.setActiveTargets(targets)
        }

        val tabs = JTabbedPane()
        tabs.addTab("Target Backends", JScrollPane(targetsPanel))
        tabs.addTab("Extensions", JScrollPane(extensionsPanel))

        val modulesPanel = JPanel(BorderLayout(6, 6)).apply {
            border = BorderFactory.createTitledBorder("Built-in Modules (comma-separated, e.g. fs, path, http, crypto)")
            add(modulesField, BorderLayout.CENTER)
            add(lazyLoadCheckBox, BorderLayout.SOUTH)
        }

        val buttonPanel = JPanel(FlowLayout(FlowLayout.RIGHT))
        val cancelButton = JButton("Cancel").apply {
            addActionListener {
                applied = false
                dispose()
            }
        }
        val applyButton = JButton("Apply").apply {
            addActionListener {
                onApplyClicked()
            }
        }
        buttonPanel.add(cancelButton)
        buttonPanel.add(applyButton)

        add(tabs, BorderLayout.CENTER)
        val southPanel = JPanel(BorderLayout()).apply {
            add(modulesPanel, BorderLayout.NORTH)
            add(buttonPanel, BorderLayout.SOUTH)
        }
        add(southPanel, BorderLayout.SOUTH)
        setSize(680, 560)
        setLocationRelativeTo(owner)
    }

    /**
     * Collects current module names entered by the user.
     */
    open fun selectedModuleNames(): Set<String> =
        modulesField.text
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(linkedSetOf())

    protected open fun onApplyClicked() {
        val selectedTargets = targetsPanel.selectedTargets()
        if (selectedTargets.isEmpty()) {
            JOptionPane.showMessageDialog(
                this,
                "Please select at least one KNode target backend.",
                "Invalid KNode Target Selection",
                JOptionPane.ERROR_MESSAGE
            )
            return
        }
        service.updateProjectConfiguration(
            projectDir = projectDir,
            backends = selectedTargets,
            modules = selectedModuleNames(),
            extensions = extensionsPanel.selectedExtensions(),
            lazyLoadModules = lazyLoadCheckBox.isSelected
        )
        applied = true
        dispose()
    }
}
