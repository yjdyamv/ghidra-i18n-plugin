/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import ghidra.framework.Application;
import generic.jar.ResourceFile;

/**
 * Central manager for the Ghidra I18n extension: owns the configuration, the
 * translation engine, the Swing translator and the missing-string collector.
 */
public class I18nManager {

	private static final Logger LOG = Logger.getLogger(I18nManager.class.getName());

	public static final String MODULE_NAME = "GhidraI18n";
	public static final String UNIFIED_PACKS_RESOURCE = "i18n/packs.json";

	private static final I18nManager INSTANCE = new I18nManager();

	public static class LocaleInfo {
		public String code;
		public String name;
		public String file;
		public String version;
		public String description;
		public boolean builtin;
		public String source;
		/** Absolute path of a user override pack, if any. */
		public String userFile;

		@Override
		public String toString() {
			String n = name == null ? code : name;
			return code + " - " + n + (builtin ? "" : " (user)");
		}
	}

	private final I18nConfig config;
	private final MissingCollector missing;
	private final TranslationEngine engine;
	private final SwingTranslator translator;

	private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private volatile boolean initialized;
	private volatile String packSource = "";
	/** Parsed root of the built-in unified packs.json. */
	private volatile JsonObject unifiedRoot;
	private final List<String> loadErrors = Collections.synchronizedList(new ArrayList<>());
	private final Map<String, LocaleInfo> localeInfos = new LinkedHashMap<>();

	private I18nManager() {
		this.config = new I18nConfig();
		this.missing = new MissingCollector();
		this.engine = new TranslationEngine(missing);
		this.translator = new SwingTranslator(engine, config);
		this.engine.setEnabled(config.isEnabled());
		this.engine.setCollectMissing(config.isCollectMissing());
	}

	public static I18nManager getInstance() {
		return INSTANCE;
	}

	public I18nConfig getConfig() {
		return config;
	}

	public TranslationEngine getEngine() {
		return engine;
	}

	public SwingTranslator getTranslator() {
		return translator;
	}

	public MissingCollector getMissingCollector() {
		return missing;
	}

	public boolean isInitialized() {
		return initialized;
	}

	public String getPackSource() {
		return packSource;
	}

	public List<String> getLoadErrors() {
		synchronized (loadErrors) {
			return new ArrayList<>(loadErrors);
		}
	}

	/** Called once from the ModuleInitializer at application startup. */
	public synchronized void initialize() {
		if (initialized) {
			return;
		}
		initialized = true;
		loadErrors.clear();
		discoverLocales();

		String locale = resolveLocale(config.getLocale());
		if (!locale.equals(config.getLocale())) {
			config.setLocale(locale);
		}
		applyLocaleInternal(locale);
		translator.install();

		Runtime.getRuntime().addShutdownHook(new Thread(this::flushMissing, "GhidraI18n-shutdown"));
		LOG.info("Ghidra I18n initialized: locale=" + locale + ", source=" + packSource);
	}

	private void flushMissing() {
		try {
			LanguagePack pack = engine.getPack();
			String locale = pack != null && pack.locale != null ? pack.locale : config.getLocale();
			missing.flushIfDirty(getMissingAutoFile(locale), locale);
		}
		catch (Throwable t) {
			// ignore shutdown errors
		}
	}

	public File getMissingAutoFile(String locale) {
		return new File(new File(I18nConfig.getUserI18nDir(), "missing"),
			"missing_" + locale + ".tsv");
	}

	public File getUserPacksDir() {
		return new File(I18nConfig.getUserI18nDir(), "packs");
	}

	// ------------------------------------------------------------------
	// Locale discovery / loading
	// ------------------------------------------------------------------

	private void discoverLocales() {
		localeInfos.clear();
		unifiedRoot = null;
		// Pseudo-locale that turns translation off and restores the original English UI.
		LocaleInfo original = new LocaleInfo();
		original.code = I18nConfig.ORIGINAL_LOCALE;
		original.name = "English (original)";
		original.description = "Original untranslated user interface";
		original.builtin = true;
		original.source = "original";
		localeInfos.put(original.code, original);
		// 1) Built-in unified pack file (installed extension data dir first, then classpath).
		String packsJson = readTextResource(UNIFIED_PACKS_RESOURCE);
		if (packsJson != null) {
			try {
				JsonElement parsed = JsonParser.parseString(packsJson);
				if (!parsed.isJsonObject()) {
					throw new IllegalStateException("top-level value is not an object");
				}
				JsonObject root = parsed.getAsJsonObject();
				JsonElement localesEl = root.get("locales");
				if (localesEl == null || !localesEl.isJsonObject()) {
					throw new IllegalStateException("missing locales object");
				}
				unifiedRoot = root;
				for (Map.Entry<String, JsonElement> e : localesEl.getAsJsonObject().entrySet()) {
					if (e.getValue() == null || !e.getValue().isJsonObject()) {
						continue;
					}
					JsonObject o = e.getValue().getAsJsonObject();
					LocaleInfo info = new LocaleInfo();
					info.code = getString(o, "locale");
					if (info.code == null || info.code.isBlank()) {
						info.code = e.getKey();
					}
					info.name = getString(o, "name");
					info.file = "packs.json";
					info.version = getString(o, "version");
					info.description = getString(o, "description");
					info.builtin = true;
					info.source = "builtin";
					if (info.code != null && !info.code.isBlank()) {
						localeInfos.put(info.code, info);
					}
				}
			}
			catch (Exception e) {
				unifiedRoot = null;
				loadErrors.add("Failed to parse i18n/packs.json: " + e.getMessage());
				LOG.log(Level.WARNING, "Failed to parse i18n/packs.json", e);
			}
		}

		// 2) User packs directory: <user settings>/i18n/packs/*.json
		File dir = getUserPacksDir();
		File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".json"));
		if (files != null) {
			Arrays.sort(files, Comparator.comparing(File::getName));
			for (File f : files) {
				String name = f.getName();
				String code = name.substring(0, name.length() - 5);
				try {
					LanguagePack p = readPackFile(f);
					if (p == null) {
						continue;
					}
					if (p.locale != null && !p.locale.isBlank()) {
						code = p.locale;
					}
					LocaleInfo info = localeInfos.get(code);
					if (info == null) {
						info = new LocaleInfo();
						info.code = code;
						info.builtin = false;
						localeInfos.put(code, info);
					}
					info.userFile = f.getAbsolutePath();
					info.source = info.builtin ? "builtin+user" : "user";
					if (p.name != null && !p.name.isBlank()) {
						info.name = p.name;
					}
					if (p.version != null && !p.version.isBlank()) {
						info.version = p.version;
					}
					if (p.description != null && !p.description.isBlank()) {
						info.description = p.description;
					}
				}
				catch (Exception e) {
					loadErrors.add("Failed to read user pack " + name + ": " + e.getMessage());
					LOG.log(Level.WARNING, "Failed to read user pack " + name, e);
				}
			}
		}
	}

	public List<LocaleInfo> availableLocales() {
		List<LocaleInfo> list = new ArrayList<>(localeInfos.values());
		list.sort((a, b) -> {
			if (a.builtin != b.builtin) {
				return a.builtin ? -1 : 1;
			}
			return String.valueOf(a.code).compareTo(String.valueOf(b.code));
		});
		return list;
	}

	public LocaleInfo getLocaleInfo(String code) {
		return localeInfos.get(code);
	}

	/**
	 * Load a pack for the given locale. Built-in packs are loaded from the extension's
	 * data directory (or classpath); a user pack with the same locale overlays them.
	 */
	private LanguagePack loadPack(String code) {
		if (I18nConfig.ORIGINAL_LOCALE.equalsIgnoreCase(code)) {
			packSource = "original";
			return null;
		}
		LocaleInfo info = localeInfos.get(code);
		LanguagePack pack = null;
		if (info != null && info.builtin) {
			pack = loadBuiltinPack(code);
			if (pack != null) {
				packSource = "builtin:packs.json#" + code;
			}
		}
		// User override / user pack with the same locale code
		File userPack = new File(getUserPacksDir(), code + ".json");
		if (!userPack.isFile() && info != null && info.userFile != null &&
			!info.userFile.isBlank()) {
			File f = new File(info.userFile);
			if (f.isFile()) {
				userPack = f;
			}
		}
		if (userPack.isFile()) {
			LanguagePack user = readPackFile(userPack);
			if (user != null) {
				if (pack == null) {
					pack = user;
					if (pack.locale == null || pack.locale.isBlank()) {
						pack.locale = code;
					}
					packSource = "user:" + userPack.getAbsolutePath();
				}
				else {
					pack.merge(user);
					packSource = packSource + " + user:" + userPack.getAbsolutePath();
				}
			}
		}
		if (pack != null) {
			if (pack.locale == null || pack.locale.isBlank()) {
				pack.locale = code;
			}
			pack.prepare();
		}
		return pack;
	}

	private LanguagePack loadBuiltinPack(String code) {
		JsonObject root = unifiedRoot;
		if (root == null) {
			return null;
		}
		JsonElement localesEl = root.get("locales");
		if (localesEl == null || !localesEl.isJsonObject()) {
			return null;
		}
		JsonElement metaEl = localesEl.getAsJsonObject().get(code);
		if (metaEl == null || !metaEl.isJsonObject()) {
			return null;
		}
		try {
			LanguagePack pack = gson.fromJson(metaEl, LanguagePack.class);
			ensureCollections(pack);
			if (pack.locale == null || pack.locale.isBlank()) {
				pack.locale = code;
			}
			JsonElement transEl = root.get("translations");
			if (transEl != null && transEl.isJsonObject()) {
				for (Map.Entry<String, JsonElement> e : transEl.getAsJsonObject().entrySet()) {
					JsonElement valueEl = e.getValue();
					if (valueEl == null || !valueEl.isJsonObject()) {
						continue;
					}
					JsonElement t = valueEl.getAsJsonObject().get(code);
					if (t != null && !t.isJsonNull() && t.isJsonPrimitive()) {
						String s = t.getAsString();
						if (s != null && !s.isEmpty()) {
							pack.translations.put(e.getKey(), s);
						}
					}
				}
			}
			pack.prepare();
			return pack;
		}
		catch (Exception e) {
			loadErrors.add("Failed to load locale " + code + " from i18n/packs.json: " + e.getMessage());
			LOG.log(Level.WARNING, "Failed to load locale " + code + " from i18n/packs.json", e);
			return null;
		}
	}

	private LanguagePack readPackFile(File file) {
		try (Reader r = new InputStreamReader(new FileInputStream(file),
			StandardCharsets.UTF_8)) {
			LanguagePack p = gson.fromJson(r, LanguagePack.class);
			ensureCollections(p);
			return p;
		}
		catch (Exception e) {
			loadErrors.add("Failed to parse " + file.getName() + ": " + e.getMessage());
			LOG.log(Level.WARNING, "Failed to parse " + file, e);
			return null;
		}
	}

	private static void ensureCollections(LanguagePack p) {
		if (p == null) {
			return;
		}
		if (p.translations == null) {
			p.translations = new LinkedHashMap<>();
		}
		if (p.contexts == null) {
			p.contexts = new LinkedHashMap<>();
		}
		if (p.patterns == null) {
			p.patterns = new ArrayList<>();
		}
		if (p.ignore == null) {
			p.ignore = new ArrayList<>();
		}
		if (p.ignorePatterns == null) {
			p.ignorePatterns = new ArrayList<>();
		}
	}

	/**
	 * Read a text resource from the extension module data directory (preferred, so
	 * edits to installed files take effect on reload), or from the classpath.
	 */
	private String readTextResource(String relativePath) {
		// Module data file: Application.getModuleDataFile(module, path) -> <ext>/data/<path>
		try {
			ResourceFile rf = Application.getModuleDataFile(MODULE_NAME, relativePath);
			File f = rf.getFile(false);
			if (f != null && f.isFile()) {
				return readFileText(f);
			}
			try (InputStream in = rf.getInputStream()) {
				return readStreamText(in);
			}
		}
		catch (Throwable t) {
			// fall through to classpath
		}
		InputStream in = openResource(relativePath);
		if (in != null) {
			try (InputStream is = in) {
				return readStreamText(is);
			}
			catch (IOException e) {
				// ignore
			}
		}
		return null;
	}

	private InputStream openResource(String path) {
		String p = path.startsWith("/") ? path : "/" + path;
		InputStream in = I18nManager.class.getResourceAsStream(p);
		if (in != null) {
			return in;
		}
		ClassLoader cl = Thread.currentThread().getContextClassLoader();
		if (cl != null) {
			return cl.getResourceAsStream(p.startsWith("/") ? p.substring(1) : p);
		}
		return null;
	}

	private static String readFileText(File f) throws IOException {
		try (InputStream in = new FileInputStream(f)) {
			return readStreamText(in);
		}
	}

	private static String readStreamText(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[8192];
		int n;
		while ((n = in.read(buf)) >= 0) {
			out.write(buf, 0, n);
		}
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String getString(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
	}

	// ------------------------------------------------------------------
	// Runtime controls
	// ------------------------------------------------------------------

	private String resolveLocale(String requested) {
		if (requested != null && localeInfos.containsKey(requested)) {
			return requested;
		}
		// Never silently switch a missing pack to a different language; fall back to the
		// untranslated original UI instead.
		if (localeInfos.containsKey(I18nConfig.ORIGINAL_LOCALE)) {
			return I18nConfig.ORIGINAL_LOCALE;
		}
		if (localeInfos.containsKey(I18nConfig.DEFAULT_LOCALE)) {
			return I18nConfig.DEFAULT_LOCALE;
		}
		return localeInfos.isEmpty() ? I18nConfig.ORIGINAL_LOCALE
				: localeInfos.keySet().iterator().next();
	}

	private void applyLocaleInternal(String code) {
		LanguagePack pack = loadPack(code);
		engine.setPack(pack);
		engine.setEnabled(config.isEnabled());
		engine.setCollectMissing(config.isCollectMissing());
	}

	/** Switch the active locale and reload the UI. */
	public synchronized void setLocale(String code) {
		if (code == null || code.isBlank()) {
			return;
		}
		String resolved = resolveLocale(code);
		config.setLocale(resolved);
		config.save();
		applyLocaleInternal(resolved);
		translator.reload();
	}

	/** Reload language pack files from disk and re-apply. */
	public synchronized void reload() {
		loadErrors.clear();
		discoverLocales();
		String locale = resolveLocale(config.getLocale());
		if (!locale.equals(config.getLocale())) {
			config.setLocale(locale);
		}
		applyLocaleInternal(locale);
		translator.reload();
	}

	public synchronized void setEnabled(boolean enabled) {
		config.setEnabled(enabled);
		config.save();
		engine.setEnabled(enabled);
		if (enabled) {
			translator.rescanAll();
		}
		else {
			translator.revertAll();
		}
	}

	public synchronized void setTranslateTooltips(boolean b) {
		config.setTranslateTooltips(b);
		config.save();
		translator.reload();
	}

	public synchronized void setTranslateBorders(boolean b) {
		config.setTranslateBorders(b);
		config.save();
		translator.reload();
	}

	public synchronized void setCollectMissing(boolean b) {
		config.setCollectMissing(b);
		config.save();
		engine.setCollectMissing(b);
	}

	/** Apply all settings from the settings dialog with a single UI reload. */
	public synchronized void applySettings(boolean enabled, String locale,
			boolean tooltips, boolean borders, boolean collect) {
		config.setEnabled(enabled);
		if (locale != null && !locale.isBlank()) {
			config.setLocale(locale);
		}
		config.setTranslateTooltips(tooltips);
		config.setTranslateBorders(borders);
		config.setCollectMissing(collect);
		config.save();
		loadErrors.clear();
		discoverLocales();
		String active = resolveLocale(config.getLocale());
		if (!active.equals(config.getLocale())) {
			config.setLocale(active);
		}
		applyLocaleInternal(active);
		engine.setEnabled(enabled);
		engine.setCollectMissing(collect);
		translator.reload();
	}

	/** Actively scan all loaded windows for untranslated UI text before exporting. */
	public int scanLoadedWindowsForMissing() {
		return translator.scanLoadedWindowsForMissing();
	}

	public void exportMissing(File file) throws IOException {
		LanguagePack pack = engine.getPack();
		String locale = pack != null && pack.locale != null ? pack.locale : config.getLocale();
		missing.export(file, locale);
	}

	public String getStatsText() {
		LanguagePack pack = engine.getPack();
		LocaleInfo info = localeInfos.get(
			pack != null && pack.locale != null ? pack.locale : config.getLocale());
		StringBuilder sb = new StringBuilder();
		sb.append("Ghidra I18n\n");
		sb.append("Enabled: ").append(config.isEnabled()).append('\n');
		sb.append("Locale: ").append(config.getLocale());
		if (info != null && info.name != null) {
			sb.append(" (").append(info.name).append(')');
		}
		sb.append('\n');
		sb.append("Pack source: ").append(packSource).append('\n');
		if (pack != null) {
			sb.append("Translations: ").append(pack.getTranslationCount()).append('\n');
			sb.append("Context overrides: ").append(pack.getContextCount()).append('\n');
			sb.append("Pattern rules: ").append(pack.getPatternCount()).append('\n');
			sb.append("Pack version: ").append(pack.version == null ? "-" : pack.version)
					.append('\n');
		}
		else {
			sb.append("Translations: 0 (no pack loaded)\n");
		}
		sb.append("Untranslated collected: ").append(missing.size()).append('\n');
		sb.append("Auto-export file: ").append(getMissingAutoFile(config.getLocale()))
				.append('\n');
		sb.append("User packs dir: ").append(getUserPacksDir()).append('\n');
		sb.append("Translate tooltips: ").append(config.isTranslateTooltips()).append('\n');
		sb.append("Translate borders: ").append(config.isTranslateBorders()).append('\n');
		sb.append("Collect missing: ").append(config.isCollectMissing()).append('\n');
		sb.append("Translator installed: ").append(translator.isInstalled()).append('\n');
		sb.append("Tracked components: ").append(translator.getTrackedComponentCount())
				.append('\n');
		List<String> errs = getLoadErrors();
		if (!errs.isEmpty()) {
			sb.append("Load errors:\n");
			for (String e : errs) {
				sb.append("  - ").append(e).append('\n');
			}
		}
		return sb.toString();
	}
}
