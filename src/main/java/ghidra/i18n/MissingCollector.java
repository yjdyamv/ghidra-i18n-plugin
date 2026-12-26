/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Collects UI strings that could not be translated so that language packs can be
 * improved over time. Data is kept in memory and can be exported to TSV or JSON.
 */
public class MissingCollector {

	public static class Entry {
		public final String source;
		public final AtomicLong count = new AtomicLong();
		public final Set<String> contexts = ConcurrentHashMap.newKeySet();
		public volatile long lastSeen;

		Entry(String source) {
			this.source = source;
		}
	}

	private static final int MAX_LENGTH = 300;
	private static final int MAX_CONTEXTS = 5;

	private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
	private volatile boolean dirty;

	public void record(String source, List<String> contextList) {
		if (source == null) {
			return;
		}
		String s = source.trim();
		if (s.length() < 2 || s.length() > MAX_LENGTH) {
			return;
		}
		if (s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
			return;
		}
		if (!containsLetter(s)) {
			return;
		}
		Entry e = entries.computeIfAbsent(s, Entry::new);
		e.count.incrementAndGet();
		e.lastSeen = System.currentTimeMillis();
		if (contextList != null) {
			for (String ctx : contextList) {
				if (ctx != null && !ctx.isBlank() && ctx.length() <= 200 &&
					e.contexts.size() < MAX_CONTEXTS) {
					e.contexts.add(ctx);
				}
			}
		}
		dirty = true;
	}

	private static boolean containsLetter(String s) {
		for (int i = 0; i < s.length();) {
			int cp = s.codePointAt(i);
			i += Character.charCount(cp);
			if (Character.isLetter(cp)) {
				return true;
			}
		}
		return false;
	}

	public int size() {
		return entries.size();
	}

	public boolean isDirty() {
		return dirty;
	}

	public void clear() {
		entries.clear();
		dirty = false;
	}

	/** Export collected strings to TSV (default) or JSON (if the file ends with .json). */
	public void export(File file, String locale) throws IOException {
		File parent = file.getParentFile();
		if (parent != null) {
			parent.mkdirs();
		}
		if (file.getName().toLowerCase(Locale.ROOT).endsWith(".json")) {
			exportJson(file, locale);
		}
		else {
			exportTsv(file, locale);
		}
	}

	private List<Entry> sortedEntries() {
		List<Entry> list = new ArrayList<>(entries.values());
		list.sort((a, b) -> {
			int c = Long.compare(b.count.get(), a.count.get());
			return c != 0 ? c : a.source.compareTo(b.source);
		});
		return list;
	}

	public void exportTsv(File file, String locale) throws IOException {
		List<Entry> list = sortedEntries();
		try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(file),
			StandardCharsets.UTF_8))) {
			w.println("# Ghidra I18n untranslated strings");
			w.println("# locale: " + (locale == null ? "" : locale));
			w.println("# count\tsource\tcontexts");
			for (Entry e : list) {
				w.print(e.count.get());
				w.print('\t');
				w.print(escapeTsv(e.source));
				w.print('\t');
				w.print(escapeTsv(String.join(" ; ", new TreeSet<>(e.contexts))));
				w.println();
			}
		}
	}

	private static String escapeTsv(String s) {
		return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
				.replace("\r", "\\r");
	}

	public void exportJson(File file, String locale) throws IOException {
		List<Entry> list = sortedEntries();
		Map<String, Object> root = new LinkedHashMap<>();
		root.put("locale", locale);
		root.put("generatedAt", new Date().toString());
		Map<String, Object> missing = new LinkedHashMap<>();
		for (Entry e : list) {
			Map<String, Object> info = new LinkedHashMap<>();
			info.put("count", e.count.get());
			info.put("contexts", new ArrayList<>(new TreeSet<>(e.contexts)));
			missing.put(e.source, info);
		}
		root.put("missing", missing);
		Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
		try (Writer w = new OutputStreamWriter(new FileOutputStream(file),
			StandardCharsets.UTF_8)) {
			gson.toJson(root, w);
		}
	}

	/** Write the TSV to the given file if new strings were collected. */
	public synchronized void flushIfDirty(File file, String locale) {
		if (!dirty || entries.isEmpty()) {
			return;
		}
		try {
			exportTsv(file, locale);
			dirty = false;
		}
		catch (IOException e) {
			// ignore; will retry on next flush
		}
	}

	public Map<String, Entry> snapshot() {
		return new LinkedHashMap<>(entries);
	}
}
