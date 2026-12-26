/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import ghidra.framework.plugintool.util.PluginPackage;
import resources.ResourceManager;

/**
 * Legacy plugin package kept so older saved tool files that reference the
 * "GhidraI18n" package still load without warnings. The I18n plugin itself
 * lives in the standard "Ghidra Core" package so it is automatically enabled
 * in the project window and existing tools.
 */
public class I18nPluginPackage extends PluginPackage {

	public static final String NAME = "GhidraI18n";

	public I18nPluginPackage() {
		super(NAME, ResourceManager.loadImage("images/applications-development-web.png"),
			"Plugins providing runtime localization (i18n) of the Ghidra user interface.",
			UTILITY_PRIORITY);
	}
}
