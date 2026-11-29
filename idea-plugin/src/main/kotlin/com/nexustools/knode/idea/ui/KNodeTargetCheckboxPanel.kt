package com.nexustools.knode.idea.ui

import com.nexustools.knode.idea.model.KNodeTargetBackend
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridLayout
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JPanel

/**
 * Reusable Swing panel allowing users to toggle KNode KMP targets and apply quick preset profiles.
 */
open class KNodeTargetCheckboxPanel(
    initialSelection: Set<KNodeTargetBackend> = KNodeTargetBackend.serverDefaults()
) : JPanel(BorderLayout()) {
    private val checkboxes = linkedMapOf<KNodeTargetBackend, JCheckBox>()
    private var changeListener: ((Set<KNodeTargetBackend>) -> Unit)? = null

    init {
        border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
        val presetBar = JPanel(FlowLayout(FlowLayout.LEFT, 6, 4))
        presetBar.add(presetButton("Server Defaults") { setSelectedTargets(KNodeTargetBackend.serverDefaults()) })
        presetBar.add(presetButton("Desktop") { setSelectedTargets(KNodeTargetBackend.desktopDefaults()) })
        presetBar.add(presetButton("Mobile") { setSelectedTargets(KNodeTargetBackend.mobileDefaults()) })
        presetBar.add(presetButton("Web + Node.js") { setSelectedTargets(KNodeTargetBackend.jsAndWasmDefaults()) })
        presetBar.add(presetButton("All Targets") { setSelectedTargets(KNodeTargetBackend.allTargets()) })

        val groupsPanel = JPanel()
        groupsPanel.layout = BoxLayout(groupsPanel, BoxLayout.Y_AXIS)
        for (category in KNodeTargetBackend.Category.values()) {
            val targets = KNodeTargetBackend.values().filter { it.category == category }
            if (targets.isEmpty()) continue
            val catPanel = JPanel(GridLayout(0, 2, 6, 4))
            catPanel.border = BorderFactory.createTitledBorder(category.title)
            for (target in targets) {
                val cb = JCheckBox(target.displayName, target in initialSelection)
                cb.addActionListener {
                    changeListener?.invoke(selectedTargets())
                }
                checkboxes[target] = cb
                catPanel.add(cb)
            }
            groupsPanel.add(catPanel)
            groupsPanel.add(Box.createVerticalStrut(6))
        }

        add(presetBar, BorderLayout.NORTH)
        add(groupsPanel, BorderLayout.CENTER)
    }

    /**
     * Sets a listener invoked when target checkboxes or presets update the active target selection.
     */
    open fun setOnSelectionChanged(listener: ((Set<KNodeTargetBackend>) -> Unit)?) {
        changeListener = listener
    }

    /**
     * Programmatically updates checked targets and notifies the change listener.
     */
    open fun setSelectedTargets(selection: Set<KNodeTargetBackend>) {
        for ((target, cb) in checkboxes) {
            cb.isSelected = target in selection
        }
        changeListener?.invoke(selectedTargets())
    }

    /**
     * Returns all currently checked [KNodeTargetBackend] values.
     */
    open fun selectedTargets(): Set<KNodeTargetBackend> =
        checkboxes.filterValues { it.isSelected }.keys.toCollection(linkedSetOf())

    /**
     * Exposes checkbox for testing and accessibility inspection.
     */
    open fun checkboxFor(backend: KNodeTargetBackend): JCheckBox? = checkboxes[backend]

    private fun presetButton(label: String, action: () -> Unit): JButton =
        JButton(label).apply {
            addActionListener { action() }
        }
}
