/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import ghidra.framework.ModuleInitializer;
import ghidra.util.Msg;

/**
 * Module initializer that installs the runtime translation engine early in the
 * Ghidra startup sequence (before any tool windows are created).
 */
public class I18nInitializer implements ModuleInitializer {

	@Override
	public String getName() {
		return "GhidraI18n";
	}

	@Override
	public void run() {
		try {
			I18nManager.getInstance().initialize();
		}
		catch (Throwable t) {
			Msg.error(this, "Ghidra I18n failed to initialize: " + t.getMessage(), t);
		}
	}
}
