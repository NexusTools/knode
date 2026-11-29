package com.nexustools.knode.idea.ui

import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeProjectTemplateType
import com.nexustools.knode.idea.service.KNodeProjectManagerService
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Frame
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.io.File
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JTextField

/**
 * Standalone KNode New Project Wizard Swing dialog allowing developers to scaffold complete
 * multiplatform KNode projects without relying on GenericUI templates.
 */
open class KNodeNewProjectWizardDialog(
    owner: Frame? = null,
    initialDirectory: File = File(System.getProperty("user.home"), "KNodeProjects"),
    private val service: KNodeProjectManagerService = KNodeProjectManagerService()
) : JDialog(owner, "New KNode Multiplatform Project", true) {
    private val projectNameField = JTextField("KNodeApp")
    private val appIdField = JTextField("com.example.knodeapp")
    private val appVersionField = JTextField("1.0.0")
    private val baseNameField = JTextField("knodeApp")
    private val locationField = JTextField(File(initialDirectory, "KNodeApp").absolutePath)
    private val templateCombo = JComboBox(KNodeProjectTemplateType.values())
    private val modulesField = JTextField("http, https, fs, path, crypto, stream, zlib")
    private val lazyLoadCheckBox = JCheckBox("Enable lazyLoadModules (dynamic kmod shared libraries)", false)
    private val targetPanel = KNodeTargetCheckboxPanel()
    private val extensionPanel = KNodeExtensionCheckboxPanel()

    var createdDirectory: File? = null
        protected set

    init {
        layout = BorderLayout(8, 8)
        templateCombo.selectedItem = KNodeProjectTemplateType.MULTIPLATFORM_SERVER
        applyTemplateDefaults(KNodeProjectTemplateType.MULTIPLATFORM_SERVER)

        templateCombo.addActionListener {
            val selected = templateCombo.selectedItem as? KNodeProjectTemplateType ?: return@addActionListener
            applyTemplateDefaults(selected)
        }
        targetPanel.setOnSelectionChanged { targets ->
            extensionPanel.setActiveTargets(targets)
        }

        val metadataPanel = buildMetadataFormPanel()
        val tabs = JTabbedPane().apply {
            addTab("Targets", JScrollPane(targetPanel))
            addTab("Extensions", JScrollPane(extensionPanel))
        }

        val buttonsPanel = JPanel(FlowLayout(FlowLayout.RIGHT)).apply {
            add(JButton("Cancel").apply {
                addActionListener {
                    createdDirectory = null
                    dispose()
                }
            })
            add(JButton("Create Project").apply {
                addActionListener { onCreateClicked() }
            })
        }

        add(metadataPanel, BorderLayout.NORTH)
        add(tabs, BorderLayout.CENTER)
        add(buttonsPanel, BorderLayout.SOUTH)
        setSize(760, 640)
        setLocationRelativeTo(owner)
    }

    /**
     * Builds the current [KNodeProjectConfig] represented by the wizard inputs.
     */
    open fun buildConfig(): KNodeProjectConfig {
        val selectedTemplate = templateCombo.selectedItem as? KNodeProjectTemplateType
            ?: KNodeProjectTemplateType.MULTIPLATFORM_SERVER
        val parsedModules = modulesField.text
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(linkedSetOf())
        return KNodeProjectConfig(
            projectName = projectNameField.text.trim(),
            appId = appIdField.text.trim(),
            appName = projectNameField.text.trim(),
            appVersion = appVersionField.text.trim(),
            baseName = baseNameField.text.trim(),
            packageName = appIdField.text.trim(),
            templateType = selectedTemplate,
            selectedBackends = targetPanel.selectedTargets(),
            selectedModules = parsedModules,
            selectedExtensions = extensionPanel.selectedExtensions(),
            lazyLoadModules = lazyLoadCheckBox.isSelected
        ).normalized()
    }

    protected open fun applyTemplateDefaults(template: KNodeProjectTemplateType) {
        targetPanel.setSelectedTargets(template.defaultTargets)
        extensionPanel.setActiveTargets(template.defaultTargets)
        extensionPanel.setSelectedExtensions(template.defaultExtensions)
        modulesField.text = template.defaultModules.joinToString(", ")
        lazyLoadCheckBox.isSelected = template.defaultLazyLoadModules
    }

    protected open fun onCreateClicked() {
        val cfg = buildConfig()
        val errors = cfg.validate()
        if (errors.isNotEmpty()) {
            JOptionPane.showMessageDialog(
                this,
                errors.joinToString("\n"),
                "Invalid KNode Project Configuration",
                JOptionPane.ERROR_MESSAGE
            )
            return
        }
        val destDir = File(locationField.text.trim())
        service.createProject(cfg, destDir)
        createdDirectory = destDir
        dispose()
    }

    private fun buildMetadataFormPanel(): JPanel {
        val panel = JPanel(GridBagLayout())
        panel.border = BorderFactory.createEmptyBorder(8, 8, 4, 8)
        val gbc = GridBagConstraints().apply {
            insets = Insets(3, 4, 3, 4)
            fill = GridBagConstraints.HORIZONTAL
        }

        fun addRow(row: Int, label: String, component: java.awt.Component, extra: java.awt.Component? = null) {
            gbc.gridy = row
            gbc.gridx = 0
            gbc.weightx = 0.0
            panel.add(JLabel(label), gbc)
            gbc.gridx = 1
            gbc.weightx = 1.0
            panel.add(component, gbc)
            if (extra != null) {
                gbc.gridx = 2
                gbc.weightx = 0.0
                panel.add(extra, gbc)
            }
        }

        val browseBtn = JButton("Browse...").apply {
            addActionListener {
                val chooser = JFileChooser(File(locationField.text)).apply {
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                }
                if (chooser.showOpenDialog(this@KNodeNewProjectWizardDialog) == JFileChooser.APPROVE_OPTION) {
                    locationField.text = chooser.selectedFile.absolutePath
                }
            }
        }

        addRow(0, "Template:", templateCombo)
        addRow(1, "Project Name:", projectNameField)
        addRow(2, "Application ID:", appIdField)
        addRow(3, "Version:", appVersionField)
        addRow(4, "Binary Name:", baseNameField)
        addRow(5, "Location:", locationField, browseBtn)
        addRow(6, "Built-in Modules:", modulesField, lazyLoadCheckBox)
        return panel
    }
}
