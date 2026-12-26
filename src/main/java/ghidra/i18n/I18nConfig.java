/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import ghidra.framework.Application;

/**
 * Persistent configuration for the Ghidra I18n extension.
 * Stored at &lt;user settings&gt;/i18n/config.properties.
 */
public class I18nConfig {

	public static final String DEFAULT_LOCALE = "zh_CN";
	/** Pseudo-locale that restores the original untranslated UI. */
	public static final String ORIGINAL_LOCALE = "en";

	private static final String KEY_ENABLED = "enabled";
	private static final String KEY_LOCALE = "locale";
	private static final String KEY_TOOLTIPS = "translateTooltips";
	private static final String KEY_BORDERS = "translateBorders";
	private static final String KEY_COLLECT = "collectMissing";

	private boolean enabled = true;
	private String locale = DEFAULT_LOCALE;
	private boolean translateTooltips = true;
	private boolean translateBorders = true;
	private boolean collectMissing = true;

	private final File configFile;

	public I18nConfig() {
		this(resolveConfigFile());
	}

	public I18nConfig(File configFile) {
		this.configFile = configFile;
		load();
	}

	public static File getUserI18nDir() {
		File base;
		try {
			base = Application.getUserSettingsDirectory();
		}
		catch (Throwable t) {
			base = new File(System.getProperty("user.home", "."), ".ghidra");
		}
		return new File(base, "i18n");
	}

	private static File resolveConfigFile() {
		return new File(getUserI18nDir(), "config.properties");
	}

	public synchronized void load() {
		Properties p = new Properties();
		if (configFile != null && configFile.isFile()) {
			try (Reader r = new InputStreamReader(new FileInputStream(configFile),
				StandardCharsets.UTF_8)) {
				p.load(r);
			}
			catch (IOException e) {
				// keep defaults
			}
		}
		enabled = Boolean.parseBoolean(p.getProperty(KEY_ENABLED, "true"));
		locale = p.getProperty(KEY_LOCALE, DEFAULT_LOCALE);
		translateTooltips = Boolean.parseBoolean(p.getProperty(KEY_TOOLTIPS, "true"));
		translateBorders = Boolean.parseBoolean(p.getProperty(KEY_BORDERS, "true"));
		collectMissing = Boolean.parseBoolean(p.getProperty(KEY_COLLECT, "true"));
		// System property overrides (useful for headless tests / troubleshooting)
		String sysEnabled = System.getProperty("ghidra.i18n.enabled");
		if (sysEnabled != null) {
			enabled = Boolean.parseBoolean(sysEnabled);
		}
		String sysLocale = System.getProperty("ghidra.i18n.locale");
		if (sysLocale != null && !sysLocale.isBlank()) {
			locale = sysLocale.trim();
		}
	}

	public synchronized void save() {
		if (configFile == null) {
			return;
		}
		File parent = configFile.getParentFile();
		if (parent != null) {
			parent.mkdirs();
		}
		Properties p = new Properties();
		p.setProperty(KEY_ENABLED, Boolean.toString(enabled));
		p.setProperty(KEY_LOCALE, locale == null ? DEFAULT_LOCALE : locale);
		p.setProperty(KEY_TOOLTIPS, Boolean.toString(translateTooltips));
		p.setProperty(KEY_BORDERS, Boolean.toString(translateBorders));
		p.setProperty(KEY_COLLECT, Boolean.toString(collectMissing));
		try (Writer w = new OutputStreamWriter(new FileOutputStream(configFile),
			StandardCharsets.UTF_8)) {
			p.store(w, "Ghidra I18n configuration");
		}
		catch (IOException e) {
			// ignore
		}
	}

	public synchronized boolean isEnabled() {
		return enabled;
	}

	public synchronized void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public synchronized String getLocale() {
		return locale;
	}

	public synchronized void setLocale(String locale) {
		if (locale != null && !locale.isBlank()) {
			this.locale = locale.trim();
		}
	}

	public synchronized boolean isTranslateTooltips() {
		return translateTooltips;
	}

	public synchronized void setTranslateTooltips(boolean translateTooltips) {
		this.translateTooltips = translateTooltips;
	}

	public synchronized boolean isTranslateBorders() {
		return translateBorders;
	}

	public synchronized void setTranslateBorders(boolean translateBorders) {
		this.translateBorders = translateBorders;
	}

	public synchronized boolean isCollectMissing() {
		return collectMissing;
	}

	public synchronized void setCollectMissing(boolean collectMissing) {
		this.collectMissing = collectMissing;
	}

}
