/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.annotations.SerializedName;

/**
 * A language pack: a JSON document describing translations for one locale.
 * <pre>
 * {
 *   "locale": "zh_CN",
 *   "name": "简体中文",
 *   "version": "1.0",
 *   "script": "han",                     // optional target script hint
 *   "rowTypeFormat": "{0}（行类型：{1}）", // optional dynamic row-type format
 *   "rowTypeOnlyFormat": "（行类型：{0}）",
 *   "translations": { "File": "文件", ... },
 *   "contexts": { "menu:File>Open|Open": "打开", ... },
 *   "patterns": [ { "regex": "Delete (.+)", "replacement": "删除 {0}" } ],
 *   "ignore": [ "Ghidra" ],
 *   "ignorePatterns": [ "^[0-9a-fA-F]+$" ]
 * }
 * </pre>
 */
public class LanguagePack {

	public static class PatternRule {
		public String regex;
		public String replacement;

		transient Pattern compiled;

		public PatternRule() {
		}

		public PatternRule(String regex, String replacement) {
			this.regex = regex;
			this.replacement = replacement;
		}
	}

	public String locale;
	public String name;
	public String version;
	public String description;
	/** Optional explicit target-script hint (e.g. "han", "kana han", "cyrillic"). */
	public String script;
	/** Optional template for "<base> (for row type: <type>)". {0}=base, {1}=type. */
	public String rowTypeFormat;
	/** Optional template for "(for row type: <type>)". {0}=type. */
	public String rowTypeOnlyFormat;

	@SerializedName("translations")
	public Map<String, String> translations = new LinkedHashMap<>();

	/** Context-qualified overrides, keyed by "&lt;context&gt;|&lt;source text&gt;". */
	@SerializedName("contexts")
	public Map<String, String> contexts = new LinkedHashMap<>();

	@SerializedName("patterns")
	public List<PatternRule> patterns = new ArrayList<>();

	@SerializedName("ignore")
	public List<String> ignore = new ArrayList<>();

	@SerializedName("ignorePatterns")
	public List<String> ignorePatterns = new ArrayList<>();

	// ---- compiled state ----
	private transient boolean prepared;
	private transient Set<String> ignoreSet = new HashSet<>();
	private transient List<Pattern> ignoreRegexes = new ArrayList<>();
	private transient List<PatternRule> compiledRules = new ArrayList<>();

	public LanguagePack() {
	}

	/** Overlay another pack (e.g. user override) on top of this one. */
	public void merge(LanguagePack other) {
		if (other == null) {
			return;
		}
		if (other.name != null && !other.name.isBlank()) {
			name = other.name;
		}
		if (other.version != null && !other.version.isBlank()) {
			version = other.version;
		}
		if (other.description != null && !other.description.isBlank()) {
			description = other.description;
		}
		if (other.script != null && !other.script.isBlank()) {
			script = other.script;
		}
		if (other.rowTypeFormat != null && !other.rowTypeFormat.isBlank()) {
			rowTypeFormat = other.rowTypeFormat;
		}
		if (other.rowTypeOnlyFormat != null && !other.rowTypeOnlyFormat.isBlank()) {
			rowTypeOnlyFormat = other.rowTypeOnlyFormat;
		}
		if (other.translations != null) {
			for (Map.Entry<String, String> e : other.translations.entrySet()) {
				if (e.getKey() != null && e.getValue() != null) {
					translations.put(e.getKey(), e.getValue());
				}
			}
		}
		if (other.contexts != null) {
			for (Map.Entry<String, String> e : other.contexts.entrySet()) {
				if (e.getKey() != null && e.getValue() != null) {
					contexts.put(e.getKey(), e.getValue());
				}
			}
		}
		if (other.patterns != null) {
			patterns.addAll(other.patterns);
		}
		if (other.ignore != null) {
			ignore.addAll(other.ignore);
		}
		if (other.ignorePatterns != null) {
			ignorePatterns.addAll(other.ignorePatterns);
		}
		prepared = false;
	}

	public void prepare() {
		if (prepared) {
			return;
		}
		ignoreSet = new HashSet<>();
		if (ignore != null) {
			for (String s : ignore) {
				if (s != null) {
					ignoreSet.add(s);
				}
			}
		}
		ignoreRegexes = new ArrayList<>();
		if (ignorePatterns != null) {
			for (String rx : ignorePatterns) {
				if (rx == null || rx.isBlank()) {
					continue;
				}
				try {
					ignoreRegexes.add(Pattern.compile(rx));
				}
				catch (Exception e) {
					// skip invalid ignore pattern
				}
			}
		}
		compiledRules = new ArrayList<>();
		if (patterns != null) {
			for (PatternRule rule : patterns) {
				if (rule == null || rule.regex == null || rule.replacement == null) {
					continue;
				}
				try {
					rule.compiled = Pattern.compile(rule.regex);
					compiledRules.add(rule);
				}
				catch (Exception e) {
					// skip invalid pattern
				}
			}
		}
		prepared = true;
	}

	public boolean isIgnored(String source) {
		prepare();
		if (source == null || source.isEmpty()) {
			return true;
		}
		if (ignoreSet.contains(source)) {
			return true;
		}
		for (Pattern p : ignoreRegexes) {
			if (p.matcher(source).matches()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * True if the given text already contains characters in the target locale's script.
	 * This prevents re-translating text that has already been localized. Locales with
	 * Latin-script targets are not detected here because the source UI text is English.
	 */
	public boolean containsTargetScript(String s) {
		if (s == null || s.isEmpty()) {
			return false;
		}
		String targetScript = resolveScript();
		if (targetScript.isEmpty()) {
			return false;
		}
		boolean cjkPunctuation = hasScript(targetScript, "han") ||
			hasScript(targetScript, "kana") || hasScript(targetScript, "hangul");
		for (int i = 0; i < s.length();) {
			int cp = s.codePointAt(i);
			i += Character.charCount(cp);
			if (matchesScript(targetScript, cp) ||
				(cjkPunctuation && isCjkPunctuation(cp))) {
				return true;
			}
		}
		return false;
	}

	private String resolveScript() {
		if (script != null && !script.isBlank()) {
			return script.trim().toLowerCase(Locale.ROOT);
		}
		if (locale == null || locale.isBlank()) {
			return "";
		}
		String lang = locale.replace('-', '_');
		int sep = lang.indexOf('_');
		if (sep > 0) {
			lang = lang.substring(0, sep);
		}
		lang = lang.toLowerCase(Locale.ROOT);
		switch (lang) {
			case "zh":
				return "han";
			case "ja":
				return "kana han";
			case "ko":
				return "hangul";
			case "ru":
			case "uk":
			case "bg":
			case "sr":
			case "mk":
			case "be":
			case "ab":
			case "ba":
			case "tt":
			case "kk":
				return "cyrillic";
			case "ar":
			case "fa":
			case "ur":
			case "ps":
				return "arabic";
			case "he":
			case "iw":
				return "hebrew";
			case "hi":
			case "mr":
			case "ne":
			case "sa":
				return "devanagari";
			case "th":
				return "thai";
			case "el":
				return "greek";
			default:
				return "";
		}
	}

	private static boolean hasScript(String scriptList, String name) {
		for (String part : scriptList.split("[,\\s]+")) {
			if (part.equals(name)) {
				return true;
			}
		}
		return false;
	}

	private static boolean matchesScript(String scriptList, int cp) {
		for (String name : scriptList.split("[,\\s]+")) {
			switch (name) {
				case "han":
					if (isCjk(cp)) {
						return true;
					}
					break;
				case "kana":
					if (isHiragana(cp) || isKatakana(cp)) {
						return true;
					}
					break;
				case "hangul":
					if (isHangul(cp)) {
						return true;
					}
					break;
				case "cyrillic":
					if ((cp >= 0x0400 && cp <= 0x052F) || (cp >= 0x2DE0 && cp <= 0x2DFF) ||
						(cp >= 0xA640 && cp <= 0xA69F)) {
						return true;
					}
					break;
				case "arabic":
					if ((cp >= 0x0600 && cp <= 0x06FF) || (cp >= 0x0750 && cp <= 0x077F) ||
						(cp >= 0x08A0 && cp <= 0x08FF) || (cp >= 0xFB50 && cp <= 0xFDFF) ||
						(cp >= 0xFE70 && cp <= 0xFEFF)) {
						return true;
					}
					break;
				case "hebrew":
					if (cp >= 0x0590 && cp <= 0x05FF) {
						return true;
					}
					break;
				case "devanagari":
					if ((cp >= 0x0900 && cp <= 0x097F) || (cp >= 0xA8E0 && cp <= 0xA8FF)) {
						return true;
					}
					break;
				case "thai":
					if (cp >= 0x0E00 && cp <= 0x0E7F) {
						return true;
					}
					break;
				case "greek":
					if ((cp >= 0x0370 && cp <= 0x03FF) || (cp >= 0x1F00 && cp <= 0x1FFF)) {
						return true;
					}
					break;
				default:
					break;
			}
		}
		return false;
	}

	private static boolean isCjk(int cp) {
		return (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) ||
			(cp >= 0xF900 && cp <= 0xFAFF) || (cp >= 0x20000 && cp <= 0x2FA1F);
	}

	private static boolean isCjkPunctuation(int cp) {
		return (cp >= 0x3000 && cp <= 0x303F) || (cp >= 0xFF01 && cp <= 0xFF5E);
	}

	private static boolean isHiragana(int cp) {
		return cp >= 0x3040 && cp <= 0x309F;
	}

	private static boolean isKatakana(int cp) {
		return cp >= 0x30A0 && cp <= 0x30FF;
	}

	private static boolean isHangul(int cp) {
		return (cp >= 0xAC00 && cp <= 0xD7AF) || (cp >= 0x1100 && cp <= 0x11FF);
	}

	/**
	 * Look up a translation. Returns null if no translation applies.
	 */
	public String lookup(String source, List<String> contextList, boolean allowPatterns) {
		return lookupInternal(source, contextList, allowPatterns, true);
	}

	/** Exact-only lookup (no pattern rules, no ellipsis fallback). */
	public String lookupExact(String source, List<String> contextList) {
		if (source == null || source.isEmpty()) {
			return null;
		}
		prepare();
		if (isIgnored(source) || containsTargetScript(source)) {
			return null;
		}
		String t = translations.get(source);
		if (t != null && !t.isEmpty()) {
			return t;
		}
		t = lookupContext(source, contextList);
		if (t != null && !t.isEmpty()) {
			return t;
		}
		return null;
	}

	private String lookupContext(String source, List<String> contextList) {
		if (contextList == null || contextList.isEmpty() || contexts.isEmpty()) {
			return null;
		}
		for (String ctx : contextList) {
			if (ctx == null || ctx.isEmpty()) {
				continue;
			}
			String t = contexts.get(ctx + "|" + source);
			if (t != null && !t.isEmpty()) {
				return t;
			}
		}
		return null;
	}

	private String lookupInternal(String source, List<String> contextList, boolean allowPatterns,
			boolean allowEllipsis) {
		if (source == null || source.isEmpty()) {
			return null;
		}
		prepare();
		if (isIgnored(source) || containsTargetScript(source)) {
			return null;
		}
		String t = translations.get(source);
		if (t != null && !t.isEmpty()) {
			return t;
		}
		t = lookupContext(source, contextList);
		if (t != null && !t.isEmpty()) {
			return t;
		}
		if (allowEllipsis) {
			String base = null;
			String suffix = null;
			if (source.endsWith("...")) {
				base = source.substring(0, source.length() - 3);
				suffix = "...";
			}
			else if (source.endsWith("\u2026")) {
				base = source.substring(0, source.length() - 1);
				suffix = "\u2026";
			}
			if (base != null && !base.isEmpty()) {
				String bt = lookupInternal(base, contextList, allowPatterns, false);
				if (bt != null) {
					return bt + suffix;
				}
			}
		}
		if (allowPatterns) {
			for (PatternRule rule : compiledRules) {
				if (rule.compiled == null) {
					continue;
				}
				Matcher m = rule.compiled.matcher(source);
				if (m.matches()) {
					return applyReplacement(rule.replacement, m);
				}
			}
		}
		return null;
	}

	private static final Pattern GROUP_REF = Pattern.compile("\\{(\\d+)\\}");

	private static String applyReplacement(String replacement, Matcher m) {
		Matcher gm = GROUP_REF.matcher(replacement);
		StringBuilder sb = new StringBuilder();
		int last = 0;
		while (gm.find()) {
			sb.append(replacement, last, gm.start());
			int idx;
			try {
				idx = Integer.parseInt(gm.group(1));
			}
			catch (NumberFormatException e) {
				idx = -1;
			}
			// {0} refers to capture group 1, {1} to capture group 2, ...
			String val = (idx >= 0 && idx < m.groupCount()) ? m.group(idx + 1) : "";
			sb.append(val == null ? "" : val);
			last = gm.end();
		}
		sb.append(replacement, last, replacement.length());
		return sb.toString();
	}

	public int getTranslationCount() {
		return translations == null ? 0 : translations.size();
	}

	public int getContextCount() {
		return contexts == null ? 0 : contexts.size();
	}

	public int getPatternCount() {
		return patterns == null ? 0 : patterns.size();
	}
}
