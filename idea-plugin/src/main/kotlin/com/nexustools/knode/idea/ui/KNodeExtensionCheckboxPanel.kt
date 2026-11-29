package com.nexustools.knode.idea.ui

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeTargetBackend
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Reusable Swing panel displaying KNode extension checkboxes grouped by category, supporting
 * transitive dependency locking ([setLockedRequiredExtensions]) and target compatibility hints.
 */
open class KNodeExtensionCheckboxPanel(
    initialSelection: Set<KNodeExtensionModule> = emptySet(),
    initialTargets: Set<KNodeTargetBackend> = KNodeTargetBackend.serverDefaults()
) : JPanel(BorderLayout()) {
    private val checkboxes = linkedMapOf<KNodeExtensionModule, JCheckBox>()
    private val lockedRequirements = linkedMapOf<KNodeExtensionModule, LinkedHashSet<String>>()
    private var activeTargets: Set<KNodeTargetBackend> = initialTargets.toCollection(linkedSetOf())
    private var changeListener: ((Set<KNodeExtensionModule>) -> Unit)? = null

    init {
        border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
        val content = JPanel()
        content.layout = BoxLayout(content, BoxLayout.Y_AXIS)

        for (category in KNodeExtensionModule.Category.values()) {
            val items = KNodeExtensionModule.values().filter { it.category == category }
            if (items.isEmpty()) continue
            val groupPanel = JPanel(GridLayout(0, 1, 4, 4))
            groupPanel.border = BorderFactory.createTitledBorder(category.title)
            for (ext in items) {
                val cb = JCheckBox(ext.displayName, ext in initialSelection)
                cb.toolTipText = ext.description
                cb.addActionListener {
                    enforceDependencySelection(ext)
                    changeListener?.invoke(selectedExtensions())
                }
                checkboxes[ext] = cb
                groupPanel.add(cb)
            }
            content.add(groupPanel)
            content.add(Box.createVerticalStrut(6))
        }

        val hintLabel = JLabel("Extensions required by downstream plugins or features are locked automatically.")
        add(content, BorderLayout.CENTER)
        add(hintLabel, BorderLayout.SOUTH)
        refreshCheckboxStates()
    }

    /**
     * Registers a callback triggered whenever extension checkboxes change.
     */
    open fun setOnSelectionChanged(listener: ((Set<KNodeExtensionModule>) -> Unit)?) {
        changeListener = listener
    }

    /**
     * Updates active backend targets so incompatible extensions display target compatibility warnings.
     */
    open fun setActiveTargets(targets: Set<KNodeTargetBackend>) {
        activeTargets = targets.toCollection(linkedSetOf())
        refreshCheckboxStates()
    }

    /**
     * Replaces external requirement locks (`module -> reasons`) so required extensions remain checked and locked.
     */
    open fun setLockedRequiredExtensions(requirements: Map<KNodeExtensionModule, Set<String>>) {
        lockedRequirements.clear()
        for ((ext, reasons) in requirements) {
            if (reasons.isNotEmpty()) {
                lockedRequirements.getOrPut(ext) { linkedSetOf() }.addAll(reasons)
            }
        }
        refreshCheckboxStates()
    }

    /**
     * Programmatically sets checked extensions while preserving locked required extensions.
     */
    open fun setSelectedExtensions(selection: Set<KNodeExtensionModule>) {
        val expanded = KNodeExtensionModule.expandDependencies(selection)
        for ((ext, cb) in checkboxes) {
            cb.isSelected = ext in expanded || ext in lockedRequirements
        }
        refreshCheckboxStates()
    }

    /**
     * Returns all selected extensions (including locked and transitive dependency extensions).
     */
    open fun selectedExtensions(): Set<KNodeExtensionModule> {
        val raw = checkboxes.filterValues { it.isSelected }.keys
        return KNodeExtensionModule.expandDependencies(raw)
    }

    /**
     * Exposes checkbox for testing and assistive inspection.
     */
    open fun checkboxFor(module: KNodeExtensionModule): JCheckBox? = checkboxes[module]

    private fun enforceDependencySelection(changed: KNodeExtensionModule) {
        if (checkboxes[changed]?.isSelected == true) {
            for (depId in changed.dependencyIds) {
                val dep = KNodeExtensionModule.findByIdOrNull(depId) ?: continue
                checkboxes[dep]?.isSelected = true
            }
        }
    }

    private fun refreshCheckboxStates() {
        for ((ext, cb) in checkboxes) {
            val reasons = lockedRequirements[ext].orEmpty()
            val locked = reasons.isNotEmpty()
            val supported = ext.supportsAny(activeTargets)
            if (locked) {
                cb.isSelected = true
                cb.isEnabled = false
                cb.toolTipText = "${ext.description} (Required by: ${reasons.sorted().joinToString(", ")})"
            } else {
                cb.isEnabled = true
                cb.toolTipText = if (supported) {
                    ext.description
                } else {
                    "${ext.description} [Excluded on Web Browser target; active on non-Web targets]"
                }
            }
        }
    }
}
