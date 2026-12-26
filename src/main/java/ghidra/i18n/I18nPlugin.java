/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.awt.*;
import java.io.File;

import javax.swing.*;

import docking.ActionContext;
import docking.action.DockingAction;
import docking.action.MenuData;
import ghidra.app.CorePluginPackage;
import ghidra.app.plugin.PluginCategoryNames;
import ghidra.framework.main.ApplicationLevelPlugin;
import ghidra.framework.plugintool.Plugin;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.util.Msg;

/**
 * Application-level plugin that exposes the Ghidra I18n controls under
 * Tools -&gt; Ghidra I18n in every tool (including the front-end tool).
 */
@PluginInfo(
	status = PluginStatus.RELEASED,
	packageName = CorePluginPackage.NAME,
	category = PluginCategoryNames.COMMON,
	shortDescription = "Runtime localization (i18n) for the Ghidra user interface",
	description = "Translates Ghidra's Swing user interface at runtime using JSON language packs. " +
		"Supports switching locales, reloading packs, and exporting untranslated strings.")
public class I18nPlugin extends Plugin implements ApplicationLevelPlugin {

	private DockingAction settingsAction;
	private DockingAction reloadAction;
	private DockingAction exportAction;
	private DockingAction statsAction;

	public I18nPlugin(PluginTool tool) {
		super(tool);
	}

	@Override
	protected void init() {
		// Some tools (notably Version Tracking) remove every other plugin during their
		// own init(), which nulls our inherited 'tool' field before PluginManager calls
		// init() on us.  In that case we have already been disposed; do not throw.
		if (tool == null) {
			return;
		}
		I18nManager mgr = I18nManager.getInstance();
		if (!mgr.isInitialized()) {
			try {
				mgr.initialize();
			}
			catch (Throwable t) {
				Msg.error(this, "Ghidra I18n failed to initialize: " + t.getMessage(), t);
			}
		}

		settingsAction = new DockingAction("I18n Settings", getName()) {
			@Override
			public void actionPerformed(ActionContext context) {
				showSettings();
			}
		};
		settingsAction.setMenuBarData(new MenuData(
			new String[] { "Tools", "Ghidra I18n", "Language Settings..." }));
		settingsAction.setEnabled(true);
		tool.addAction(settingsAction);

		reloadAction = new DockingAction("I18n Reload Language Pack", getName()) {
			@Override
			public void actionPerformed(ActionContext context) {
				reloadPacks();
			}
		};
		reloadAction.setMenuBarData(
			new MenuData(new String[] { "Tools", "Ghidra I18n", "Reload Language Pack" }));
		reloadAction.setEnabled(true);
		tool.addAction(reloadAction);

		exportAction = new DockingAction("I18n Export Untranslated Strings", getName()) {
			@Override
			public void actionPerformed(ActionContext context) {
				exportMissing();
			}
		};
		exportAction.setMenuBarData(new MenuData(
			new String[] { "Tools", "Ghidra I18n", "Export Untranslated Strings..." }));
		exportAction.setEnabled(true);
		tool.addAction(exportAction);

		statsAction = new DockingAction("I18n Statistics", getName()) {
			@Override
			public void actionPerformed(ActionContext context) {
				showStats();
			}
		};
		statsAction.setMenuBarData(
			new MenuData(new String[] { "Tools", "Ghidra I18n", "Translation Statistics..." }));
		statsAction.setEnabled(true);
		tool.addAction(statsAction);
	}

	@Override
	protected void dispose() {
		if (tool == null) {
			return;
		}
		if (settingsAction != null) {
			tool.removeAction(settingsAction);
		}
		if (reloadAction != null) {
			tool.removeAction(reloadAction);
		}
		if (exportAction != null) {
			tool.removeAction(exportAction);
		}
		if (statsAction != null) {
			tool.removeAction(statsAction);
		}
	}

	private void showSettings() {
		I18nSettingsDialog dialog = new I18nSettingsDialog(I18nManager.getInstance());
		tool.showDialogOnActiveWindow(dialog);
	}

	private void reloadPacks() {
		I18nManager mgr = I18nManager.getInstance();
		mgr.reload();
		LanguagePack pack = mgr.getEngine().getPack();
		String msg = pack == null ? "No language pack loaded."
				: "Language pack reloaded: " + pack.locale + " (" + pack.getTranslationCount() +
					" translations)";
		Msg.showInfo(this, tool.getActiveWindow(), "Ghidra I18n", msg);
	}

	private void exportMissing() {
		I18nManager mgr = I18nManager.getInstance();
		int scannedWindows = mgr.scanLoadedWindowsForMissing();
		String locale = mgr.getConfig().getLocale();
		File defaultFile = new File(I18nConfig.getUserI18nDir(),
			"missing_" + locale + ".tsv");
		JFileChooser chooser = new JFileChooser();
		chooser.setDialogTitle("Export Untranslated Strings");
		chooser.setSelectedFile(defaultFile);
		int result = chooser.showSaveDialog(tool.getActiveWindow());
		if (result != JFileChooser.APPROVE_OPTION) {
			return;
		}
		File file = chooser.getSelectedFile();
		try {
			mgr.exportMissing(file);
			Msg.showInfo(this, tool.getActiveWindow(), "Ghidra I18n",
				"Scanned " + scannedWindows + " loaded windows and exported " +
					mgr.getMissingCollector().size() + " untranslated strings to:\n" +
					file.getAbsolutePath());
		}
		catch (Exception e) {
			Msg.showError(this, tool.getActiveWindow(), "Ghidra I18n",
				"Failed to export untranslated strings: " + e.getMessage(), e);
		}
	}

	private void showStats() {
		I18nManager mgr = I18nManager.getInstance();
		JTextArea area = new JTextArea(mgr.getStatsText());
		area.setEditable(false);
		area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		JScrollPane scroll = new JScrollPane(area);
		scroll.setPreferredSize(new Dimension(640, 420));
		JOptionPane.showMessageDialog(tool.getActiveWindow(), scroll, "Ghidra I18n Statistics",
			JOptionPane.INFORMATION_MESSAGE);
	}
}
