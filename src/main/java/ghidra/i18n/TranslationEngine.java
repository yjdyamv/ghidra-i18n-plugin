/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates individual strings using the active {@link LanguagePack}. Thread-safe.
 */
public class TranslationEngine {

	private static final Pattern HTML_TEXT = Pattern.compile(">([^<>]+)(?=<|$)");
	private static final Pattern HTML_BR = Pattern.compile("(?i)<br\\s*/?>");
	private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	private static final Pattern TRAILING_PAREN = Pattern.compile("^(.*\\S)\\s+\\(([^()]*)\\)$");
	private static final Pattern ROW_TYPE_SUFFIX = Pattern.compile("^(.*\\S)\\s+\\(for row type:\\s*([^()]+)\\)$");
	private static final Pattern ROW_TYPE_ONLY = Pattern.compile("^\\(for row type:\\s*([^()]+)\\)$");
	private static final Pattern SUFFIXED_NAME = Pattern.compile("^(.*\\S)_(\\d+)$");
	private static final String[] COMPOSITE_PREFIXES = { "Show ", "Display ", "Toggle " };
	private static final Pattern DATA_SIZE = Pattern.compile(
		"^\\d+(?:[.,]\\d+)?\\s*(?:[KMGTPE]?B|[kKmMgGtTpP][bB])$");
	private static final Pattern HTML_NUM_ENTITY =
		Pattern.compile("&#(?:x([0-9a-fA-F]+)|(\\d+));");

	private volatile LanguagePack pack;
	private volatile boolean enabled = true;
	private volatile boolean collectMissing = true;
	private final MissingCollector missing;

	public TranslationEngine(MissingCollector missing) {
		this.missing = missing;
	}

	public void setPack(LanguagePack pack) {
		this.pack = pack;
	}

	public LanguagePack getPack() {
		return pack;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void setCollectMissing(boolean collectMissing) {
		this.collectMissing = collectMissing;
	}

	public boolean isCollectMissing() {
		return collectMissing;
	}

	public MissingCollector getMissingCollector() {
		return missing;
	}

	public String translate(String text, List<String> contexts) {
		return translate(text, contexts, true, true);
	}

	public String translateExact(String text, List<String> contexts, boolean recordMissing) {
		return translate(text, contexts, false, recordMissing);
	}

	/**
	 * Translate a string. Leading/trailing whitespace is preserved. Returns the
	 * original text when no translation applies.
	 */
	public String translate(String text, List<String> contexts, boolean allowPatterns,
			boolean recordMissing) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		LanguagePack p = pack;
		if (!enabled || p == null) {
			return text;
		}
		if (!hasTranslatableContent(text)) {
			return text;
		}
		if (p.containsTargetScript(text)) {
			return text;
		}

		// Exact match on the raw string (handles HTML documents and multi-line entries).
		String raw = p.lookupExact(text, contexts);
		if (raw != null) {
			return raw;
		}

		int start = 0;
		int end = text.length();
		while (start < end && Character.isWhitespace(text.charAt(start))) {
			start++;
		}
		while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
			end--;
		}
		if (start >= end) {
			return text;
		}
		String leading = text.substring(0, start);
		String core = text.substring(start, end);
		String trailing = text.substring(end);

		String translated;
		if (isHtml(core)) {
			translated = translateHtml(core, contexts, allowPatterns, recordMissing);
			if (translated == null) {
				return text;
			}
			return leading + translated + trailing;
		}

		if (core.indexOf('\n') >= 0) {
			translated = translateMultiline(core, contexts, allowPatterns, recordMissing);
			if (translated == null) {
				return text;
			}
			return leading + translated + trailing;
		}

		translated = lookupCore(core, contexts, allowPatterns, recordMissing);
		if (translated == null) {
			return text;
		}
		return leading + translated + trailing;
	}

	private String lookupCore(String core, List<String> contexts, boolean allowPatterns,
			boolean recordMissing) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		String t = translateWithRowTypeSuffix(core, contexts, allowPatterns);
		if (t != null) {
			return t;
		}
		t = p.lookup(core, contexts, allowPatterns);
		if (t != null) {
			return t;
		}
		t = translateWithTrailingSuffix(core, contexts, allowPatterns);
		if (t != null) {
			return t;
		}
		t = translateWithNumericSuffix(core, contexts, allowPatterns);
		if (t != null) {
			return t;
		}
		t = translateCompositePrefix(core, contexts, allowPatterns);
		if (t != null) {
			return t;
		}
		if (recordMissing && shouldRecordMissing(p, core, contexts)) {
			missing.record(core, contexts);
		}
		return null;
	}

	private boolean shouldRecordMissing(LanguagePack p, String text, List<String> contexts) {
		if (!collectMissing || p == null || text == null || text.isBlank()) {
			return false;
		}
		if (p.isIgnored(text) || p.containsTargetScript(text) ||
			containsTargetScriptEntity(p, text)) {
			return false;
		}
		if (text.startsWith("Ghidra I18n:")) {
			return false;
		}
		if (text.startsWith("missing_") && text.endsWith(".tsv")) {
			return false;
		}
		return !isDataContext(contexts) && !isDataValue(text, contexts);
	}

	/** HTML texts may encode already-translated target-script characters as numeric entities. */
	private static boolean containsTargetScriptEntity(LanguagePack p, String text) {
		if (p == null || text == null || text.indexOf("&#") < 0) {
			return false;
		}
		Matcher m = HTML_NUM_ENTITY.matcher(text);
		while (m.find()) {
			try {
				int cp = m.group(1) != null ? Integer.parseInt(m.group(1), 16)
						: Integer.parseInt(m.group(2));
				if (Character.isValidCodePoint(cp) &&
					p.containsTargetScript(new String(Character.toChars(cp)))) {
					return true;
				}
			}
			catch (NumberFormatException ignored) {
				// malformed entity
			}
		}
		return false;
	}

	/** File sizes, dates and project names in renderers/window titles are data, not labels. */
	private static boolean isDataValue(String text, List<String> contexts) {
		String trimmed = text.trim();
		if (DATA_SIZE.matcher(trimmed).matches()) {
			return true;
		}
		if (contexts == null) {
			return false;
		}
		for (String ctx : contexts) {
			if (ctx == null) {
				continue;
			}
			if (ctx.startsWith("class:")) {
				String cls = ctx.substring(6);
				if (cls.contains("DateCellRenderer") || cls.contains("DateRenderer")) {
					return true;
				}
			}
			if (ctx.startsWith("win:")) {
				int ti = ctx.indexOf("title:");
				if (ti >= 0) {
					String title = ctx.substring(ti + 6).trim();
					String project = null;
					if (title.startsWith("Ghidra：")) {
						project = title.substring("Ghidra：".length()).trim();
					}
					else if (title.startsWith("Ghidra:")) {
						project = title.substring("Ghidra:".length()).trim();
					}
					if (project != null && (project.equals(trimmed) || title.equals(trimmed))) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** Data renderers expose file names/identifiers, not UI labels; do not report them. */
	private static boolean isDataContext(List<String> contexts) {
		if (contexts == null || contexts.isEmpty()) {
			return false;
		}
		for (String ctx : contexts) {
			if (ctx == null || !ctx.startsWith("class:")) {
				continue;
			}
			String cls = ctx.substring(6);
			if (cls.contains("FileRenderer") || cls.contains("FileTree") ||
				cls.contains("FileList") || cls.contains("TableCellRenderer") ||
				cls.equals("GTreeRenderer") || cls.equals("DataTypeTreeRenderer")) {
				return true;
			}
		}
		return false;
	}

	private String translateCompositePrefix(String core, List<String> contexts,
			boolean allowPatterns) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		for (String prefix : COMPOSITE_PREFIXES) {
			if (!core.startsWith(prefix) || core.length() <= prefix.length()) {
				continue;
			}
			String head = prefix.trim();
			String tail = core.substring(prefix.length()).trim();
			if (tail.isEmpty()) {
				continue;
			}
			String headT = p.lookup(head, contexts, false);
			if (headT == null) {
				continue;
			}
			String tailT = lookupCore(tail, contexts, allowPatterns, false);
			if (tailT == null) {
				continue;
			}
			boolean space = !tailT.isEmpty() && isAsciiAlnum(tailT.charAt(0));
			return headT + (space ? " " : "") + tailT;
		}
		return null;
	}

	private static boolean isAsciiAlnum(char c) {
		return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
	}

	/**
	 * Handles names with a one-up numeric suffix, e.g. duplicated tool names such as
	 * "Debugger_1" or "Version Tracking_1". Translates the base name and keeps the suffix.
	 */
	private String translateWithRowTypeSuffix(String core, List<String> contexts,
			boolean allowPatterns) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		Matcher m = ROW_TYPE_SUFFIX.matcher(core);
		if (m.matches()) {
			String base = m.group(1);
			String rowType = m.group(2);
			String baseT = lookupCore(base, contexts, allowPatterns, false);
			if (baseT == null || baseT.equals(base)) {
				return null;
			}
			if (p.rowTypeFormat != null && !p.rowTypeFormat.isBlank()) {
				return applyRowTypeFormat(p.rowTypeFormat, baseT, rowType);
			}
			return baseT + " (for row type: " + rowType + ")";
		}
		m = ROW_TYPE_ONLY.matcher(core);
		if (m.matches()) {
			if (p.rowTypeOnlyFormat != null && !p.rowTypeOnlyFormat.isBlank()) {
				return applyRowTypeFormat(p.rowTypeOnlyFormat, "", m.group(1));
			}
		}
		return null;
	}

	private static String applyRowTypeFormat(String format, String base, String rowType) {
		return format.replace("{0}", base == null ? "" : base)
				.replace("{1}", rowType == null ? "" : rowType);
	}

	private String translateWithNumericSuffix(String core, List<String> contexts,
			boolean allowPatterns) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		Matcher m = SUFFIXED_NAME.matcher(core);
		if (!m.matches()) {
			return null;
		}
		String base = m.group(1);
		String suffix = m.group(2);
		String tb = p.lookup(base, contexts, allowPatterns);
		if (tb != null && !tb.equals(base)) {
			return tb + "_" + suffix;
		}
		return null;
	}

	/**
	 * Ghidra appends key bindings to toolbar tooltips, e.g.
	 * "Save Program (Ctrl+S)" or "Go To Next Data (shift-click inverts direction) (Ctrl+Shift+D)".
	 * Strip trailing parenthetical suffixes until the base text matches, then re-attach the
	 * suffixes unchanged.
	 */
	private String translateWithTrailingSuffix(String core, List<String> contexts,
			boolean allowPatterns) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		String rest = core;
		StringBuilder suffix = new StringBuilder();
		for (int guard = 0; guard < 3; guard++) {
			Matcher m = TRAILING_PAREN.matcher(rest);
			if (!m.matches()) {
				return null;
			}
			String base = m.group(1);
			String part = m.group(2);
			if (base.isEmpty() || part.isEmpty()) {
				return null;
			}
			String translatedPart = p.lookup(part, contexts, allowPatterns);
			suffix.insert(0, " (" + (translatedPart != null ? translatedPart : part) + ")");
			rest = base;
			String tb = p.lookup(rest, contexts, allowPatterns);
			if (tb != null) {
				return tb + suffix;
			}
		}
		return null;
	}

	private String translateMultiline(String text, List<String> contexts, boolean allowPatterns,
			boolean recordMissing) {
		String[] lines = text.split("\n", -1);
		boolean any = false;
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				sb.append('\n');
			}
			String line = lines[i];
			if (line.isBlank()) {
				sb.append(line);
				continue;
			}
			int start = 0;
			int end = line.length();
			while (start < end && Character.isWhitespace(line.charAt(start))) {
				start++;
			}
			while (end > start && Character.isWhitespace(line.charAt(end - 1))) {
				end--;
			}
			String core = line.substring(start, end);
			String t = lookupCore(core, contexts, allowPatterns, false);
			if (t != null) {
				any = true;
				sb.append(line, 0, start).append(t).append(line, end, line.length());
			}
			else {
				sb.append(line);
			}
		}
		if (!any) {
			if (recordMissing && shouldRecordMissing(pack, text, contexts)) {
				missing.record(text, contexts);
			}
			return null;
		}
		return sb.toString();
	}

	private String translateHtml(String html, List<String> contexts, boolean allowPatterns,
			boolean recordMissing) {
		LanguagePack p = pack;
		if (p == null) {
			return null;
		}
		String plain = htmlToPlain(html);
		if (plain != null && !plain.isBlank()) {
			String trimmed = plain.trim();
			String collapsed = WHITESPACE.matcher(trimmed).replaceAll(" ");
			String pt = lookupCore(collapsed, contexts, allowPatterns, false);
			if (pt == null && !collapsed.equals(trimmed)) {
				pt = lookupCore(trimmed, contexts, allowPatterns, false);
			}
			if (pt != null) {
				return toHtml(pt);
			}
		}
		Matcher m = HTML_TEXT.matcher(html);
		StringBuilder sb = new StringBuilder();
		int last = 0;
		boolean any = false;
		while (m.find()) {
			String node = m.group(1);
			String t = translateHtmlNode(node, contexts, allowPatterns);
			sb.append(html, last, m.start(1));
			if (t != null) {
				any = true;
				sb.append(t);
			}
			else {
				sb.append(node);
			}
			last = m.end(1);
		}
		sb.append(html, last, html.length());
		if (!any) {
			if (recordMissing && shouldRecordMissing(p, html, contexts)) {
				missing.record(html, contexts);
			}
			return null;
		}
		return sb.toString();
	}

	private String translateHtmlNode(String node, List<String> contexts, boolean allowPatterns) {
		if (node == null || node.isEmpty() || node.isBlank()) {
			return null;
		}
		int start = 0;
		int end = node.length();
		while (start < end && Character.isWhitespace(node.charAt(start))) {
			start++;
		}
		while (end > start && Character.isWhitespace(node.charAt(end - 1))) {
			end--;
		}
		String core = node.substring(start, end);
		if (!hasTranslatableContent(core)) {
			return null;
		}
		LanguagePack p = pack;
		if (p == null || p.containsTargetScript(core)) {
			return null;
		}
		String t = lookupCore(core, contexts, allowPatterns, false);
		if (t == null) {
			return null;
		}
		return node.substring(0, start) + t + node.substring(end);
	}

	private static String htmlToPlain(String html) {
		if (html == null) {
			return null;
		}
		String s = HTML_BR.matcher(html).replaceAll("\n");
		s = HTML_TAG.matcher(s).replaceAll("");
		s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
				.replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
		return s.trim();
	}

	private static String toHtml(String text) {
		String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		escaped = escaped.replace("\n", "<br>");
		return "<html>" + escaped + "</html>";
	}

	private static boolean isHtml(String s) {
		String lower = s.toLowerCase(Locale.ROOT);
		return lower.startsWith("<html") || lower.startsWith("<!doctype html");
	}

	/** True if the text contains at least one Unicode letter. */
	public static boolean hasTranslatableContent(String s) {
		if (s == null || s.isEmpty()) {
			return false;
		}
		for (int i = 0; i < s.length();) {
			int cp = s.codePointAt(i);
			i += Character.charCount(cp);
			if (Character.isLetter(cp)) {
				return true;
			}
		}
		return false;
	}

	/** Build a small immutable-ish context list. */
	public static List<String> contexts(String... ctx) {
		List<String> list = new ArrayList<>(ctx.length);
		for (String c : ctx) {
			if (c != null && !c.isEmpty()) {
				list.add(c);
			}
		}
		return list;
	}
}
