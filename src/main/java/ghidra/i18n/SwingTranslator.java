/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.awt.*;
import java.awt.EventQueue;
import java.awt.event.AWTEventListener;
import java.awt.event.ComponentEvent;
import java.awt.event.ContainerEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.List;

import javax.accessibility.Accessible;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.TitledBorder;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.MenuItemUI;
import javax.swing.event.ChangeEvent;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.text.JTextComponent;
import javax.swing.tree.TreeCellRenderer;

import docking.widgets.label.AbstractHtmlLabel;
import docking.widgets.label.GIconLabel;
import docking.widgets.label.GDLabel;
import docking.widgets.label.GLabel;
import sun.misc.Unsafe;

/**
 * Translates live Swing components at runtime.
 * <p>
 * The translator is fully event-driven: it listens for windows opening, components being
 * shown/added, and component property changes (text, border, title, tooltip). Original
 * strings are remembered so that the UI can be reverted when translation is disabled or
 * the language pack is reloaded.
 * <p>
 * Editable text components and data views (listing, decompiler, tables, trees, lists,
 * graphs, consoles, editors, ...) are deliberately left untouched.
 */
public class SwingTranslator {

	private static final String[] BLACKLIST_CLASS_TOKENS = {
		"Listing", "Decompiler", "Clang", "CodeViewer", "Hex", "ByteViewer", "Graph",
		"TextViewer", "Console", "Terminal", "ScriptEditor", "CodeEditor", "TextEditor"
	};

	private static final class CompState {
		boolean listeners;

		String textOrig;
		String textApplied;
		String textAttempted;

		String tipOrig;
		String tipApplied;
		String tipAttempted;

		String tipCompOrig;
		String tipCompApplied;
		String tipCompAttempted;

		String titleOrig;
		String titleApplied;
		String titleAttempted;

		final Map<Integer, String> tabOrig = new HashMap<>();
		final Map<Integer, String> tabApplied = new HashMap<>();
		final Map<Integer, String> tabAttempted = new HashMap<>();
		final Map<Integer, JLabel> tabLabels = new HashMap<>();

		final Map<Integer, String> headOrig = new HashMap<>();
		final Map<Integer, String> headApplied = new HashMap<>();
		final Map<Integer, String> headAttempted = new HashMap<>();
	}

	private final TranslationEngine engine;
	private final I18nConfig config;

	/** All state is only mutated on the EDT. */
	private final Map<Component, CompState> states = new WeakHashMap<>();

	/** TitledBorder -> {original, applied, attempted} */
	private final Map<TitledBorder, String[]> borderStates = new WeakHashMap<>();

	/** JComboBox -> original renderer, so translated combo display text can be reverted. */
	private final Map<JComboBox<?>, ListCellRenderer<?>> comboRenderers = new WeakHashMap<>();

	/** JList -> original renderer, so translated list display text can be reverted. */
	private final Map<JList<?>, ListCellRenderer<?>> listRenderers = new WeakHashMap<>();

	/** JTree -> original renderer, so translated tree display text can be reverted. */
	private final Map<JTree, TreeCellRenderer> treeRenderers = new WeakHashMap<>();

	/** JTableHeader -> original renderer for each column, so translated header display can be reverted. */
	private final Map<JTableHeader, Map<TableColumn, TableCellRenderer>> headerRenderers =
		new WeakHashMap<>();

	/** Table headers that already have a column-model listener installed. */
	private final Set<JTableHeader> headerColumnListeners =
		Collections.newSetFromMap(new WeakHashMap<>());

	/** Text components (Tip of Day, non-editable editors) with document listeners installed. */
	private final Set<JTextComponent> textDocListeners =
		Collections.newSetFromMap(new WeakHashMap<>());

	/** Cache of GTableHeaderRenderer.rendererComponent field. */
	private static final Map<Class<?>, Field> HEADER_INNER_FIELDS = new HashMap<>();

	/** FieldHeaderComp -> original label (for revert/cleanup). */
	private final Map<Component, JLabel> fieldHeaderLabels = new WeakHashMap<>();

	/** Window menu -> original UI, for painting its label translated while getText() stays "Window". */
	private final Map<JMenu, MenuItemUI> windowMenuUIs = new WeakHashMap<>();

	/** Unsafe access to JLabel.text so immutable Ghidra labels (GLabel/GHtmlLabel) can be updated. */
	private static final Unsafe UNSAFE;
	private static final long JLABEL_TEXT_OFFSET;
	private static final long ABSTRACT_BUTTON_TEXT_OFFSET;
	private static final Field HTML_IS_HTML;
	private static final Method HTML_UPDATE_VIEW;

	static {
		Unsafe u = null;
		long off = -1;
		long abOff = -1;
		try {
			Field f = Unsafe.class.getDeclaredField("theUnsafe");
			f.setAccessible(true);
			u = (Unsafe) f.get(null);
			off = u.objectFieldOffset(JLabel.class.getDeclaredField("text"));
			abOff = u.objectFieldOffset(AbstractButton.class.getDeclaredField("text"));
		}
		catch (Throwable t) {
			u = null;
			off = -1;
			abOff = -1;
		}
		UNSAFE = u;
		JLABEL_TEXT_OFFSET = off;
		ABSTRACT_BUTTON_TEXT_OFFSET = abOff;

		Field isHtml = null;
		Method updateView = null;
		try {
			isHtml = AbstractHtmlLabel.class.getDeclaredField("isHtml");
			isHtml.setAccessible(true);
			updateView = AbstractHtmlLabel.class.getDeclaredMethod("updateHtmlView");
			updateView.setAccessible(true);
		}
		catch (Throwable t) {
			isHtml = null;
			updateView = null;
		}
		HTML_IS_HTML = isHtml;
		HTML_UPDATE_VIEW = updateView;
	}

	private final ThreadLocal<Boolean> applying = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private final PropertyChangeListener propertyListener = this::onPropertyChange;

	private AWTEventListener awtListener;
	private EventQueue translatingQueue;
	private boolean installed;

	/** Coalesced deferred text/tooltip property changes. */
	private final Map<Component, Set<String>> pendingProps = new WeakHashMap<>();
	private boolean flushScheduled;

	public SwingTranslator(TranslationEngine engine, I18nConfig config) {
		this.engine = engine;
		this.config = config;
	}

	public boolean isInstalled() {
		return installed;
	}

	public int getTrackedComponentCount() {
		return states.size();
	}

	/** Install the AWT listeners. */
	public void install() {
		if (GraphicsEnvironment.isHeadless()) {
			return;
		}
		if (SwingUtilities.isEventDispatchThread()) {
			installOnEdt();
		}
		else {
			SwingUtilities.invokeLater(this::installOnEdt);
		}
	}

	private void installOnEdt() {
		if (installed) {
			return;
		}
		installed = true;

		awtListener = event -> {
			if (Boolean.TRUE.equals(applying.get()) || !engine.isEnabled()) {
				return;
			}
			try {
				handleAwtEvent(event);
			}
			catch (Throwable t) {
				// never let translation break the EDT
			}
		};
		Toolkit.getDefaultToolkit()
				.addAWTEventListener(awtListener,
					AWTEvent.WINDOW_EVENT_MASK | AWTEvent.CONTAINER_EVENT_MASK |
						AWTEvent.COMPONENT_EVENT_MASK);

		// Ghidra shows its TaskDialog before an already-queued task runnable runs on the
		// EDT.  That runnable can block the EDT for a long time (for example while a tool
		// is being created), so WINDOW_OPENED is not dispatched until the task is done.
		// Translate window titles at the front of every EDT event dispatch instead, while
		// still relying on the event-driven listener for the rest of the component tree.
		try {
			translatingQueue = new TranslatingEventQueue();
			Toolkit.getDefaultToolkit().getSystemEventQueue().push(translatingQueue);
		}
		catch (Throwable t) {
			translatingQueue = null;
		}

		rescanAllOnEdt();
	}

	public void uninstall() {
		if (SwingUtilities.isEventDispatchThread()) {
			uninstallOnEdt();
		}
		else {
			SwingUtilities.invokeLater(this::uninstallOnEdt);
		}
	}

	private void uninstallOnEdt() {
		if (!installed) {
			return;
		}
		installed = false;
		if (awtListener != null) {
			Toolkit.getDefaultToolkit().removeAWTEventListener(awtListener);
			awtListener = null;
		}
		if (translatingQueue instanceof TranslatingEventQueue) {
			try {
				((TranslatingEventQueue) translatingQueue).popQueue();
			}
			catch (Throwable t) {
				// ignore queue teardown errors during shutdown
			}
			translatingQueue = null;
		}
		revertAllOnEdt();
	}

	/** Revert all translated components to their original text, then re-scan. */
	public void reload() {
		if (SwingUtilities.isEventDispatchThread()) {
			reloadOnEdt();
		}
		else {
			SwingUtilities.invokeLater(this::reloadOnEdt);
		}
	}

	private void reloadOnEdt() {
		revertAllOnEdt();
		rescanAllOnEdt();
	}

	/** Revert everything (used when translation is disabled). */
	public void revertAll() {
		if (SwingUtilities.isEventDispatchThread()) {
			revertAllOnEdt();
		}
		else {
			SwingUtilities.invokeLater(this::revertAllOnEdt);
		}
	}

	/** Scan all currently showing windows (used when translation is re-enabled). */
	public void rescanAll() {
		if (SwingUtilities.isEventDispatchThread()) {
			rescanAllOnEdt();
		}
		else {
			SwingUtilities.invokeLater(this::rescanAllOnEdt);
		}
	}

	/**
	 * Immediately translate a single component tree (synchronous, EDT-safe).
	 * Mainly useful for tests and for callers that build UI off the EDT.
	 */
	public void translateComponent(Component c) {
		if (c == null || !engine.isEnabled()) {
			return;
		}
		runOnEdt(() -> scanComponent(c, false));
	}

	/** Restore every translated component to its original text (synchronous, EDT-safe). */
	public void restoreAllSync() {
		runOnEdt(this::revertAllOnEdt);
	}

	private static void runOnEdt(Runnable r) {
		if (SwingUtilities.isEventDispatchThread()) {
			r.run();
			return;
		}
		try {
			SwingUtilities.invokeAndWait(r);
		}
		catch (Exception e) {
			// fall back to running directly if the EDT is unavailable
			r.run();
		}
	}

	private void rescanAllOnEdt() {
		if (!engine.isEnabled()) {
			return;
		}
		for (Window w : Window.getWindows()) {
			if (w.isShowing()) {
				scanComponent(w, true);
				scanFieldHeaders(w);
			}
		}
	}

	/**
	 * Actively traverses every loaded (displayable) window and all of its component
	 * children, including hidden windows and hidden tabs, translating UI text and
	 * collecting untranslated strings along the way. Synchronous and EDT-safe.
	 *
	 * @return number of windows visited
	 */
	public int scanLoadedWindowsForMissing() {
		if (!engine.isEnabled()) {
			return 0;
		}
		int[] count = new int[1];
		runOnEdt(() -> {
			if (!engine.isEnabled()) {
				return;
			}
			Set<Window> visited = Collections.newSetFromMap(new IdentityHashMap<>());
			for (Window w : Window.getWindows()) {
				if (w == null || !w.isDisplayable() || !visited.add(w)) {
					continue;
				}
				scanComponent(w, true);
				scanFieldHeaders(w);
				count[0]++;
			}
		});
		return count[0];
	}

	// ------------------------------------------------------------------
	// Event handling
	// ------------------------------------------------------------------

	/**
	 * Runs just before the EDT dispatches any event.  Translating existing window titles
	 * here guarantees a newly created window title is localized even when another already
	 * queued runnable will block the EDT before its WINDOW_OPENED event can be handled.
	 */
	private final class TranslatingEventQueue extends EventQueue {
		void popQueue() {
			pop();
		}

		@Override
		protected void dispatchEvent(AWTEvent event) {
			if (installed && engine.isEnabled() && !Boolean.TRUE.equals(applying.get())) {
				try {
					translateWindowTitlesFast();
				}
				catch (Throwable t) {
					// never let translation break the EDT
				}
			}
			super.dispatchEvent(event);
		}
	}

	private void translateWindowTitlesFast() {
		for (Window w : Window.getWindows()) {
			if (w == null || !w.isDisplayable()) {
				continue;
			}
			String title = windowTitle(w);
			if (title == null || title.isEmpty()) {
				continue;
			}
			CompState st = states.get(w);
			if (st != null) {
				if (title.equals(st.titleApplied)) {
					continue;
				}
				if (st.titleApplied == null && title.equals(st.titleAttempted)) {
					continue;
				}
			}
			translateWindowTitle(w, false);
		}
	}

	private void handleAwtEvent(AWTEvent event) {
		if (event instanceof WindowEvent) {
			WindowEvent we = (WindowEvent) event;
			if (we.getID() == WindowEvent.WINDOW_OPENED) {
				Window w = we.getWindow();
				if (w != null && w.isShowing()) {
					scanComponent(w, true);
				}
			}
		}
		else if (event instanceof ContainerEvent) {
			// Must be checked before ComponentEvent: ContainerEvent extends ComponentEvent.
			ContainerEvent ce = (ContainerEvent) event;
			if (ce.getID() == ContainerEvent.COMPONENT_ADDED) {
				Component child = ce.getChild();
				Container parent = ce.getContainer();
				if (child == null) {
					return;
				}
				if (parent != null && parent.isShowing()) {
					scanComponent(child, true);
				}
				else {
					// Attach listeners early so border/title changes made before the
					// window is shown are translated immediately when they happen.
					attachListenersRecursively(child);
					// Menu items live in a popup that is not showing until opened, but
					// their owning menu may already be in a visible window.
					if (parent instanceof JPopupMenu) {
						Window w = windowFor(child);
						if (w != null && w.isShowing()) {
							scanComponent(child, true);
						}
					}
				}
			}
		}
		else if (event instanceof ComponentEvent) {
			ComponentEvent ce = (ComponentEvent) event;
			if (ce.getID() == ComponentEvent.COMPONENT_SHOWN) {
				Component c = ce.getComponent();
				if (c != null && c.isShowing()) {
					scanComponent(c, true);
				}
			}
		}
	}

	private void onPropertyChange(PropertyChangeEvent evt) {
		if (Boolean.TRUE.equals(applying.get()) || !engine.isEnabled()) {
			return;
		}
		Object src = evt.getSource();
		if (!(src instanceof Component)) {
			return;
		}
		String prop = evt.getPropertyName();
		Component c = (Component) src;
		boolean tabProp = c instanceof JTabbedPane &&
			("tabCount".equals(prop) || "selectedIndex".equals(prop) ||
				"indexForTitle".equals(prop));
		boolean uiProp = c instanceof JMenu && "UI".equals(prop);
		boolean headerProp = c instanceof JTableHeader && "columnModel".equals(prop);
		boolean tableProp = c instanceof JTable &&
			("model".equals(prop) || "columnModel".equals(prop));
		boolean listProp = c instanceof JList &&
			("model".equals(prop) || "cellRenderer".equals(prop));
		boolean tooltipCompProp = c instanceof JToolTip && "tipText".equals(prop);
		if (!"text".equals(prop) && !"title".equals(prop) && !"toolTipText".equals(prop) &&
			!"border".equals(prop) && !tabProp && !uiProp && !headerProp && !tableProp &&
			!listProp && !tooltipCompProp) {
			return;
		}
		// Borders, window titles and tooltip component text must update immediately
		// when Ghidra sets them (for example when a project opens or a tooltip pops up).
		// Other text/tooltip changes are coalesced into a single deferred pass so
		// transient paint-time texts are not touched mid-paint and repeated updates do
		// not flood the EDT.
		if (SwingUtilities.isEventDispatchThread() &&
			("border".equals(prop) || "title".equals(prop) || tooltipCompProp)) {
			handlePropertyChangeOnEdt(c, prop);
			return;
		}
		enqueuePropertyChange(c, prop);
	}

	private void enqueuePropertyChange(Component c, String prop) {
		boolean schedule;
		synchronized (pendingProps) {
			Set<String> set = pendingProps.computeIfAbsent(c, k -> new LinkedHashSet<>());
			set.add(prop);
			schedule = !flushScheduled;
			flushScheduled = true;
		}
		if (schedule) {
			SwingUtilities.invokeLater(this::flushPendingPropertiesOnEdt);
		}
	}

	private void flushPendingPropertiesOnEdt() {
		List<Component> comps = new ArrayList<>();
		List<List<String>> props = new ArrayList<>();
		synchronized (pendingProps) {
			for (Map.Entry<Component, Set<String>> e : pendingProps.entrySet()) {
				if (e.getKey() != null) {
					comps.add(e.getKey());
					props.add(new ArrayList<>(e.getValue()));
				}
			}
			pendingProps.clear();
			flushScheduled = false;
		}
		if (!engine.isEnabled()) {
			return;
		}
		for (int i = 0; i < comps.size(); i++) {
			Component c = comps.get(i);
			for (String prop : props.get(i)) {
				handlePropertyChangeOnEdt(c, prop);
			}
		}
	}

	private void handlePropertyChangeOnEdt(Component c, String prop) {
		boolean tableChrome = c instanceof JTableHeader || c instanceof JTable || c instanceof JList;
		if (!engine.isEnabled() ||
			(isBlacklisted(c) && !isFieldHeader(c) && !tableChrome)) {
			return;
		}
		switch (prop) {
			case "text":
				if (c instanceof JTextArea) {
					if (shouldTranslateTextArea((JTextArea) c)) {
						translateText(c, false, true);
					}
				}
				else if (c instanceof JEditorPane || c instanceof JTextPane) {
					if (shouldTranslateTextPane((JTextComponent) c)) {
						translateText(c, false, false);
					}
				}
				else {
					translateText(c, true, false);
				}
				break;
			case "title":
				if (c instanceof Window) {
					translateWindowTitle((Window) c, true);
				}
				else if (c instanceof JInternalFrame) {
					translateInternalFrameTitle((JInternalFrame) c, true);
				}
				break;
			case "toolTipText":
				if (c instanceof JComponent) {
					translateTooltip((JComponent) c, true);
				}
				break;
			case "tipText":
				if (c instanceof JToolTip) {
					translateToolTipComponent((JToolTip) c, true);
				}
				break;
			case "border":
				if (c instanceof JComponent) {
					translateBorder((JComponent) c, true);
				}
				break;
			case "tabCount":
			case "selectedIndex":
			case "indexForTitle":
				if (c instanceof JTabbedPane) {
					translateTabs((JTabbedPane) c, true);
				}
				break;
			case "model":
			case "columnModel":
				if (c instanceof JTable) {
					JTableHeader header = ((JTable) c).getTableHeader();
					if (header != null) {
						scanComponent(header, true);
					}
				}
				else if (c instanceof JTableHeader) {
					JTableHeader header = (JTableHeader) c;
					headerColumnListeners.remove(header);
					installHeaderColumnListener(header);
					translateHeader(header, true);
				}
				else if (c instanceof JList && "model".equals(prop)) {
					((JList<?>) c).repaint();
				}
				break;
			case "cellRenderer":
				if (c instanceof JList) {
					installListRenderer((JList<?>) c);
				}
				break;
			case "UI":
				if (c instanceof JMenu && "Window".equals(((JMenu) c).getText())) {
					installWindowMenuUI((JMenu) c);
				}
				break;
			default:
				break;
		}
	}

	// ------------------------------------------------------------------
	// Scanning
	// ------------------------------------------------------------------

	private void scanComponent(Component c, boolean recordMissing) {
		if (c == null) {
			return;
		}
		if (isFieldHeaderComp(c)) {
			installFieldHeaderLabel(c);
			return;
		}
		if (isFieldHeader(c)) {
			state(c);
			installListeners(c);
			translateTabs((JTabbedPane) c, recordMissing);
			return;
		}
		if (c instanceof JToolTip) {
			state(c);
			installListeners(c);
			translateToolTipComponent((JToolTip) c, recordMissing);
			return;
		}
		// Table headers are chrome, even inside blacklisted data views such as the
		// console or listing panels, so handle them before the blacklist check.
		if (c instanceof JTable) {
			state(c);
			JTableHeader header = ((JTable) c).getTableHeader();
			if (header != null) {
				scanComponent(header, recordMissing);
			}
			return;
		}
		if (c instanceof JTableHeader) {
			JTableHeader header = (JTableHeader) c;
			state(c);
			installListeners(c);
			installHeaderColumnListener(header);
			translateTooltip(header, recordMissing);
			translateHeader(header, recordMissing);
			return;
		}
		if (isBlacklisted(c)) {
			scanHeadersInBlacklisted(c, recordMissing);
			return;
		}
		state(c);

		if (c instanceof JTree) {
			installTreeRenderer((JTree) c);
			return;
		}
		if (c instanceof JList) {
			state(c);
			installListeners(c);
			installListRenderer((JList<?>) c);
			return;
		}
		if (c instanceof JEditorPane || c instanceof JTextPane) {
			JTextComponent tc = (JTextComponent) c;
			state(c);
			installListeners(c);
			if (shouldTranslateTextPane(tc)) {
				installTextDocumentListener(tc);
				translateText(c, false, false);
			}
			return;
		}

		translateOwn(c, recordMissing);
		installListeners(c);

		if (c instanceof JComponent) {
			translateTooltip((JComponent) c, recordMissing);
			translateBorder((JComponent) c, recordMissing);
		}
		if (c instanceof JTabbedPane) {
			translateTabs((JTabbedPane) c, recordMissing);
		}
		if (c instanceof JComboBox) {
			installComboRenderer((JComboBox<?>) c);
		}

		// Do not descend into text components.
		if (c instanceof JTextComponent) {
			return;
		}

		if (c instanceof JMenu) {
			JMenu menu = (JMenu) c;
			for (Component item : menu.getMenuComponents()) {
				scanComponent(item, recordMissing);
			}
		}
		if (c instanceof Container) {
			for (Component child : ((Container) c).getComponents()) {
				scanComponent(child, recordMissing);
			}
		}
	}

	private void translateOwn(Component c, boolean recordMissing) {
		if (c instanceof Window) {
			translateWindowTitle((Window) c, recordMissing);
			return;
		}
		if (c instanceof JInternalFrame) {
			translateInternalFrameTitle((JInternalFrame) c, recordMissing);
			return;
		}
		if (c instanceof JLabel || c instanceof AbstractButton) {
			if (c instanceof GIconLabel) {
				return;
			}
			// DockingWindowManager.isWindowMenuShowing() compares the top-level menu text
			// against the literal "Window".  Keep getText() as "Window" and paint the
			// translated label through a delegating UI instead.
			if (c instanceof JMenu && "Window".equals(((JMenu) c).getText())) {
				installWindowMenuUI((JMenu) c);
				return;
			}
			translateText(c, recordMissing, false);
			return;
		}
		if (c instanceof JTextArea) {
			if (shouldTranslateTextArea((JTextArea) c)) {
				installTextDocumentListener((JTextArea) c);
				translateText(c, false, true);
			}
			return;
		}
		if (c instanceof JTextField) {
			if (!((JTextField) c).isEditable()) {
				translateText(c, false, true);
			}
		}
	}

	private void installWindowMenuUI(JMenu menu) {
		ComponentUI current = menu.getUI();
		if (current instanceof WindowMenuUI) {
			return;
		}
		if (!(current instanceof MenuItemUI)) {
			return;
		}
		MenuItemUI original = (MenuItemUI) current;
		windowMenuUIs.put(menu, original);
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			menu.setUI(new WindowMenuUI(menu, original));
		}
		finally {
			applying.set(prev);
		}
		menu.repaint();
	}

	/**
	 * Paints the top-level "Window" menu label translated while keeping JMenu.getText()
	 * equal to "Window" so DockingWindowManager.isWindowMenuShowing() keeps working.
	 */
	private final class WindowMenuUI extends MenuItemUI {
		private final JMenu menu;
		private final MenuItemUI delegate;

		WindowMenuUI(JMenu menu, MenuItemUI delegate) {
			this.menu = menu;
			this.delegate = delegate;
		}

		private String swapDisplayText() {
			if (ABSTRACT_BUTTON_TEXT_OFFSET < 0) {
				return null;
			}
			String orig = menu.getText();
			if (orig == null || orig.isEmpty()) {
				return null;
			}
			String translated = engine.translate(orig, contextsFor(menu, orig), true, false);
			if (translated == null || translated.equals(orig)) {
				return null;
			}
			UNSAFE.putObject(menu, ABSTRACT_BUTTON_TEXT_OFFSET, translated);
			return orig;
		}

		private void restoreDisplayText(String orig) {
			if (orig != null) {
				UNSAFE.putObject(menu, ABSTRACT_BUTTON_TEXT_OFFSET, orig);
			}
		}

		@Override
		public void installUI(JComponent c) {
			delegate.installUI(c);
		}

		@Override
		public void uninstallUI(JComponent c) {
			delegate.uninstallUI(c);
		}

		@Override
		public void paint(Graphics g, JComponent c) {
			String orig = swapDisplayText();
			try {
				delegate.paint(g, c);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public void update(Graphics g, JComponent c) {
			String orig = swapDisplayText();
			try {
				delegate.update(g, c);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public Dimension getPreferredSize(JComponent c) {
			String orig = swapDisplayText();
			try {
				return delegate.getPreferredSize(c);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public Dimension getMinimumSize(JComponent c) {
			String orig = swapDisplayText();
			try {
				return delegate.getMinimumSize(c);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public Dimension getMaximumSize(JComponent c) {
			String orig = swapDisplayText();
			try {
				return delegate.getMaximumSize(c);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public int getBaseline(JComponent c, int width, int height) {
			String orig = swapDisplayText();
			try {
				return delegate.getBaseline(c, width, height);
			}
			finally {
				restoreDisplayText(orig);
			}
		}

		@Override
		public Component.BaselineResizeBehavior getBaselineResizeBehavior(JComponent c) {
			return delegate.getBaselineResizeBehavior(c);
		}

		@Override
		public boolean contains(JComponent c, int x, int y) {
			return delegate.contains(c, x, y);
		}

		@Override
		public int getAccessibleChildrenCount(JComponent c) {
			return delegate.getAccessibleChildrenCount(c);
		}

		@Override
		public Accessible getAccessibleChild(JComponent c, int i) {
			return delegate.getAccessibleChild(c, i);
		}
	}

	private void installTreeRenderer(JTree tree) {
		if (treeRenderers.containsKey(tree)) {
			return;
		}
		TreeCellRenderer current = tree.getCellRenderer();
		if (current instanceof TranslatingTreeRenderer) {
			return;
		}
		if (current == null) {
			return;
		}
		treeRenderers.put(tree, current);
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			tree.setCellRenderer(new TranslatingTreeRenderer(tree, current));
		}
		finally {
			applying.set(prev);
		}
		tree.repaint();
	}

	/**
	 * Translates built-in tree categories/root labels (Symbol Tree categories, Data Type
	 * Manager roots/categories) without touching user symbol or data type names.
	 */
	private final class TranslatingTreeRenderer implements TreeCellRenderer {
		private final JTree tree;
		private final TreeCellRenderer delegate;

		TranslatingTreeRenderer(JTree tree, TreeCellRenderer delegate) {
			this.tree = tree;
			this.delegate = delegate;
		}

		@Override
		public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected,
				boolean expanded, boolean leaf, int row, boolean hasFocus) {
			Component comp = delegate.getTreeCellRendererComponent(t, value, selected, expanded,
				leaf, row, hasFocus);
			if (comp == null || value == null || !isTranslatableTreeNode(value)) {
				return comp;
			}
			String orig = null;
			if (comp instanceof JLabel) {
				orig = ((JLabel) comp).getText();
			}
			else if (comp instanceof AbstractButton) {
				orig = ((AbstractButton) comp).getText();
			}
			if (orig != null && !orig.isEmpty()) {
				List<String> ctx = contextsFor(tree, orig);
				ctx.add("treenode:" + value.getClass().getSimpleName());
				String translated = engine.translate(orig, ctx, true, false);
				if (translated != null && !translated.equals(orig)) {
					if (comp instanceof JLabel) {
						((JLabel) comp).setText(translated);
					}
					else if (comp instanceof AbstractButton) {
						((AbstractButton) comp).setText(translated);
					}
				}
			}
			if (config.isTranslateTooltips() && comp instanceof JComponent) {
				String tip = ((JComponent) comp).getToolTipText();
				if (tip != null && !tip.isEmpty()) {
					List<String> ctx = contextsFor(tree, tip);
					ctx.add("treenode:" + value.getClass().getSimpleName());
					String translated = engine.translate(tip, ctx, true, false);
					if (translated != null && !translated.equals(tip)) {
						((JComponent) comp).setToolTipText(translated);
					}
				}
			}
			return comp;
		}
	}

	private static boolean isTranslatableTreeNode(Object value) {
		if (value == null) {
			return false;
		}
		String name = value.getClass().getSimpleName();
		switch (name) {
			case "ArchiveRootNode":
			case "BuiltInArchiveNode":
			case "CategoryNode":
			case "ImportsCategoryNode":
			case "ExportsCategoryNode":
			case "GlobalsCategoryNode":
			case "NamespaceCategoryNode":
			case "SymbolCategoryNode":
			case "SymbolTreeRootNode":
			case "MoreNode":
				return true;
			default:
				return false;
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private void installComboRenderer(JComboBox<?> combo) {
		if (comboRenderers.containsKey(combo)) {
			return;
		}
		ListCellRenderer<?> current = combo.getRenderer();
		if (current instanceof TranslatingComboRenderer) {
			return;
		}
		comboRenderers.put(combo, current);
		combo.setRenderer(new TranslatingComboRenderer(combo, (ListCellRenderer<Object>) current));
		combo.repaint();
	}

	/**
	 * Translates the text shown by combo box items without changing the combo box model values.
	 * Workspace names and other model values are identifiers used by application code, so only
	 * the renderer display text is translated.
	 */
	private final class TranslatingComboRenderer implements ListCellRenderer<Object> {
		private final JComboBox<?> combo;
		private final ListCellRenderer<Object> delegate;

		TranslatingComboRenderer(JComboBox<?> combo, ListCellRenderer<Object> delegate) {
			this.combo = combo;
			this.delegate = delegate;
		}

		@Override
		public Component getListCellRendererComponent(JList<?> list, Object value, int index,
				boolean isSelected, boolean cellHasFocus) {
			Component comp = delegate.getListCellRendererComponent(list, value, index,
				isSelected, cellHasFocus);
			if (comp == null || value == null) {
				return comp;
			}
			String orig = value.toString();
			if (orig == null || orig.isEmpty()) {
				return comp;
			}
			List<String> ctx = contextsFor(combo, orig);
			String translated = engine.translate(orig, ctx, true, false);
			if (translated == null || translated.equals(orig)) {
				return comp;
			}
			if (comp instanceof JLabel) {
				((JLabel) comp).setText(translated);
			}
			else if (comp instanceof AbstractButton) {
				((AbstractButton) comp).setText(translated);
			}
			return comp;
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private void installListRenderer(JList<?> list) {
		ListCellRenderer<?> current = list.getCellRenderer();
		if (current == null || current instanceof TranslatingListRenderer) {
			return;
		}
		listRenderers.put(list, current);
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			list.setCellRenderer(new TranslatingListRenderer(list, (ListCellRenderer<Object>) current));
		}
		finally {
			applying.set(prev);
		}
		list.repaint();
	}

	/**
	 * Translates text displayed by list cell renderers without altering the list model.
	 * File values are left alone because they are data, not UI chrome.
	 */
	private final class TranslatingListRenderer implements ListCellRenderer<Object> {
		private final JList<?> list;
		private final ListCellRenderer<Object> delegate;

		TranslatingListRenderer(JList<?> list, ListCellRenderer<Object> delegate) {
			this.list = list;
			this.delegate = delegate;
		}

		@Override
		public Component getListCellRendererComponent(JList<?> l, Object value, int index,
				boolean isSelected, boolean cellHasFocus) {
			Component comp = delegate.getListCellRendererComponent(l, value, index, isSelected,
				cellHasFocus);
			if (comp == null || value == null || value instanceof java.io.File) {
				return comp;
			}
			String orig = null;
			if (comp instanceof JLabel) {
				orig = ((JLabel) comp).getText();
			}
			else if (comp instanceof AbstractButton) {
				orig = ((AbstractButton) comp).getText();
			}
			if (orig != null && !orig.isEmpty()) {
				List<String> ctx = contextsFor(list, orig);
				ctx.add("listitem:" + value.getClass().getSimpleName());
				String translated = engine.translate(orig, ctx, true, false);
				if (translated != null && !translated.equals(orig)) {
					if (comp instanceof JLabel) {
						((JLabel) comp).setText(translated);
					}
					else if (comp instanceof AbstractButton) {
						((AbstractButton) comp).setText(translated);
					}
				}
			}
			if (config.isTranslateTooltips() && comp instanceof JComponent) {
				String tip = ((JComponent) comp).getToolTipText();
				if (tip != null && !tip.isEmpty()) {
					List<String> ctx = contextsFor(list, tip);
					ctx.add("listitem:" + value.getClass().getSimpleName());
					String translated = engine.translate(tip, ctx, true, false);
					if (translated != null && !translated.equals(tip)) {
						((JComponent) comp).setToolTipText(translated);
					}
				}
			}
			return comp;
		}
	}

	// ------------------------------------------------------------------
	// Text / title / tooltip / border translation
	// ------------------------------------------------------------------

	private static boolean shouldTranslateTextPane(JTextComponent tc) {
		if (tc == null || tc.isEditable() || tc instanceof JPasswordField) {
			return false;
		}
		return true;
	}

	private static boolean shouldTranslateTextArea(JTextArea area) {
		if (!area.isEditable()) {
			return true;
		}
		// Ghidra's Tip of the Day uses an editable JTextArea but sets this
		// accessible name on its tip content area.
		return area.getAccessibleContext() != null &&
			"Ghidra Tip of The Day".equals(area.getAccessibleContext().getAccessibleName());
	}

	private void installTextDocumentListener(JTextComponent tc) {
		if (!textDocListeners.add(tc)) {
			return;
		}
		tc.getDocument().addDocumentListener(new DocumentListener() {
			@Override
			public void insertUpdate(DocumentEvent e) {
				scheduleDocumentTranslation(tc);
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				scheduleDocumentTranslation(tc);
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				scheduleDocumentTranslation(tc);
			}
		});
	}

	private void scheduleDocumentTranslation(JTextComponent tc) {
		if (Boolean.TRUE.equals(applying.get()) || !engine.isEnabled()) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			if (!engine.isEnabled()) {
				return;
			}
			if (tc instanceof JTextArea) {
				if (shouldTranslateTextArea((JTextArea) tc)) {
					translateText(tc, false, true);
				}
			}
			else if (shouldTranslateTextPane(tc)) {
				translateText(tc, false, false);
			}
		});
	}

	private void translateText(Component c, boolean recordMissing, boolean exactOnly) {
		String cur = getText(c);
		if (cur == null || cur.isEmpty()) {
			return;
		}
		CompState st = state(c);
		if (st.textApplied != null && st.textApplied.equals(cur)) {
			return;
		}
		if (st.textApplied == null && st.textAttempted != null &&
			st.textAttempted.equals(cur)) {
			return;
		}
		st.textOrig = cur;
		st.textApplied = null;
		st.textAttempted = cur;

		List<String> ctx = contextsFor(c, cur);
		String t = exactOnly ? engine.translateExact(cur, ctx, recordMissing)
				: engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			st.textApplied = t;
			setTextRaw(c, t);
			if (t.equals(getText(c))) {
				st.textAttempted = null;
			}
			else {
				st.textApplied = null;
			}
		}
	}

	private void translateWindowTitle(Window w, boolean recordMissing) {
		String cur = windowTitle(w);
		if (cur == null || cur.isEmpty()) {
			return;
		}
		CompState st = state(w);
		if (st.titleApplied != null && st.titleApplied.equals(cur)) {
			return;
		}
		if (st.titleApplied == null && st.titleAttempted != null &&
			st.titleAttempted.equals(cur)) {
			return;
		}
		st.titleOrig = cur;
		st.titleApplied = null;
		st.titleAttempted = cur;

		List<String> ctx = contextsFor(w, cur);
		String t = engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			st.titleApplied = t;
			setWindowTitleRaw(w, t);
			if (t.equals(windowTitle(w))) {
				st.titleAttempted = null;
			}
			else {
				st.titleApplied = null;
			}
		}
	}

	private void translateInternalFrameTitle(JInternalFrame f, boolean recordMissing) {
		String cur = f.getTitle();
		if (cur == null || cur.isEmpty()) {
			return;
		}
		CompState st = state(f);
		if (st.titleApplied != null && st.titleApplied.equals(cur)) {
			return;
		}
		if (st.titleApplied == null && st.titleAttempted != null &&
			st.titleAttempted.equals(cur)) {
			return;
		}
		st.titleOrig = cur;
		st.titleApplied = null;
		st.titleAttempted = cur;

		List<String> ctx = contextsFor(f, cur);
		String t = engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			st.titleApplied = t;
			Boolean prev = applying.get();
			applying.set(Boolean.TRUE);
			try {
				f.setTitle(t);
			}
			finally {
				applying.set(prev);
			}
			if (t.equals(f.getTitle())) {
				st.titleAttempted = null;
			}
			else {
				st.titleApplied = null;
			}
		}
	}

	private void translateTooltip(JComponent c, boolean recordMissing) {
		if (!config.isTranslateTooltips()) {
			return;
		}
		if (c instanceof JTable || c instanceof JTree || c instanceof JList ||
			c instanceof JTextComponent) {
			return;
		}
		String cur = c.getToolTipText();
		if (cur == null || cur.isEmpty()) {
			if (recordMissing && c.isShowing()) {
				captureDynamicTooltip(c);
			}
			return;
		}
		CompState st = state(c);
		if (st.tipApplied != null && st.tipApplied.equals(cur)) {
			return;
		}
		if (st.tipApplied == null && st.tipAttempted != null &&
			st.tipAttempted.equals(cur)) {
			return;
		}
		st.tipOrig = cur;
		st.tipApplied = null;
		st.tipAttempted = cur;

		List<String> ctx = contextsFor(c, cur);
		String t = engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			st.tipApplied = t;
			Boolean prev = applying.get();
			applying.set(Boolean.TRUE);
			try {
				c.setToolTipText(t);
			}
			finally {
				applying.set(prev);
			}
			if (t.equals(c.getToolTipText())) {
				st.tipAttempted = null;
			}
			else {
				st.tipApplied = null;
			}
		}
	}

	/** Captures tooltips returned only from getToolTipText(MouseEvent) on chrome components. */
	private void captureDynamicTooltip(JComponent c) {
		if (!config.isTranslateTooltips() || !engine.isEnabled()) {
			return;
		}
		int w = c.getWidth();
		int hgt = c.getHeight();
		if (w <= 0 || hgt <= 0) {
			return;
		}
		MouseEvent me = new MouseEvent(c, MouseEvent.MOUSE_MOVED,
			System.currentTimeMillis(), 0, Math.max(1, w / 2), Math.max(1, hgt / 2), 0, false,
			MouseEvent.NOBUTTON);
		String tip = null;
		try {
			tip = c.getToolTipText(me);
		}
		catch (Throwable t) {
			return;
		}
		if (tip == null || tip.isBlank()) {
			return;
		}
		List<String> ctx = contextsFor(c, tip);
		ctx.add("tooltip:dynamic");
		engine.translate(tip, ctx, true, true);
	}

	private void translateToolTipComponent(JToolTip tip, boolean recordMissing) {
		if (!config.isTranslateTooltips()) {
			return;
		}
		String cur = tip.getTipText();
		if (cur == null || cur.isEmpty()) {
			return;
		}
		CompState st = state(tip);
		if (st.tipCompApplied != null && st.tipCompApplied.equals(cur)) {
			return;
		}
		if (st.tipCompApplied == null && st.tipCompAttempted != null &&
			st.tipCompAttempted.equals(cur)) {
			return;
		}
		st.tipCompOrig = cur;
		st.tipCompApplied = null;
		st.tipCompAttempted = cur;

		List<String> ctx = contextsFor(tip, cur);
		String t = engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			st.tipCompApplied = t;
			Boolean prev = applying.get();
			applying.set(Boolean.TRUE);
			try {
				tip.setTipText(t);
			}
			finally {
				applying.set(prev);
			}
			if (t.equals(tip.getTipText())) {
				st.tipCompAttempted = null;
			}
			else {
				st.tipCompApplied = null;
			}
		}
	}

	private void translateBorder(JComponent c, boolean recordMissing) {
		if (!config.isTranslateBorders()) {
			return;
		}
		Border b = c.getBorder();
		if (!(b instanceof TitledBorder)) {
			return;
		}
		TitledBorder tb = (TitledBorder) b;
		String cur = tb.getTitle();
		if (cur == null || cur.isEmpty()) {
			return;
		}
		String[] bs = borderStates.get(tb);
		if (bs != null) {
			if (cur.equals(bs[1])) {
				return;
			}
			if (bs[1] == null && cur.equals(bs[2])) {
				return;
			}
		}
		else {
			bs = new String[3];
			borderStates.put(tb, bs);
		}
		bs[0] = cur;
		bs[1] = null;
		bs[2] = cur;

		List<String> ctx = contextsFor(c, cur);
		String t = engine.translate(cur, ctx, true, recordMissing);
		if (t != null && !t.equals(cur)) {
			bs[1] = t;
			Boolean prev = applying.get();
			applying.set(Boolean.TRUE);
			try {
				tb.setTitle(t);
			}
			finally {
				applying.set(prev);
			}
			if (t.equals(tb.getTitle())) {
				bs[2] = null;
			}
			else {
				bs[1] = null;
			}
		}
	}

	private void translateTabs(JTabbedPane tp, boolean recordMissing) {
		CompState st = state(tp);
		int count = tp.getTabCount();
		// Drop stale index state (tabs removed).
		st.tabOrig.keySet().removeIf(i -> i >= count);
		st.tabApplied.keySet().removeIf(i -> i >= count);
		st.tabAttempted.keySet().removeIf(i -> i >= count);
		st.tabLabels.keySet().removeIf(i -> i >= count);
		for (int i = 0; i < count; i++) {
			// Ghidra's own tab components (DockingTabRenderer) render the visible
			// tab title from a GDLabel.  Translate that component and NEVER mutate
			// the JTabbedPane title model: Ghidra code uses titles as lookup keys
			// (e.g. ViewPanel.indexOfTab(name)), and changing them causes
			// AssertExceptions.
			Component tabComp = tp.getTabComponentAt(i);
			if (tabComp != null) {
				scanComponent(tabComp, recordMissing);
				continue;
			}
			// Plain tabs: display a translated JLabel as the tab component while
			// leaving the model title untouched.
			if (st.tabLabels.containsKey(i)) {
				continue;
			}
			String cur = tp.getTitleAt(i);
			if (cur == null || cur.isEmpty()) {
				continue;
			}
			List<String> ctx = contextsFor(tp, cur);
			ctx.add("tab:" + cur);
			String t = engine.translate(cur, ctx, true, recordMissing);
			if (t != null && !t.equals(cur)) {
				final JLabel label = new JLabel(t);
				Icon icon = tp.getIconAt(i);
				if (icon != null) {
					label.setIcon(icon);
				}
				String tip = tp.getToolTipTextAt(i);
				if (tip != null) {
					label.setToolTipText(tip);
				}
				// The tab component receives mouse events instead of the JTabbedPane.
				// Forward all mouse events to the pane (like Ghidra's DockingTabRenderer)
				// so selection, rollover, dragging and release handling stay intact.
				MouseAdapter forwarder = new MouseAdapter() {
					private void forward(MouseEvent e) {
						MouseEvent converted =
							SwingUtilities.convertMouseEvent(e.getComponent(), e, tp);
						tp.dispatchEvent(converted);
					}

					@Override
					public void mousePressed(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseReleased(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseClicked(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseEntered(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseExited(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseMoved(MouseEvent e) {
						forward(e);
					}

					@Override
					public void mouseDragged(MouseEvent e) {
						forward(e);
					}
				};
				label.addMouseListener(forwarder);
				label.addMouseMotionListener(forwarder);
				tp.setTabComponentAt(i, label);
				st.tabLabels.put(i, label);
			}
		}
	}

	private void scanHeadersInBlacklisted(Component c, boolean recordMissing) {
		if (c instanceof JTable || c instanceof JTableHeader) {
			scanComponent(c, recordMissing);
			return;
		}
		if (c instanceof Container) {
			for (Component child : ((Container) c).getComponents()) {
				if (child != null) {
					scanHeadersInBlacklisted(child, recordMissing);
				}
			}
		}
	}

	private void attachHeaderListenersInBlacklisted(Component c) {
		if (c instanceof JTable || c instanceof JTableHeader) {
			attachListenersRecursively(c);
			return;
		}
		if (c instanceof Container) {
			for (Component child : ((Container) c).getComponents()) {
				if (child != null) {
					attachHeaderListenersInBlacklisted(child);
				}
			}
		}
	}

	private void installHeaderRenderer(JTableHeader h, TableColumn col) {
		TableCellRenderer current = col.getHeaderRenderer();
		if (current instanceof TranslatingHeaderRenderer) {
			return;
		}
		Map<TableColumn, TableCellRenderer> map = headerRenderers.get(h);
		if (map == null) {
			map = new IdentityHashMap<>();
			headerRenderers.put(h, map);
		}
		map.put(col, current);
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			col.setHeaderRenderer(new TranslatingHeaderRenderer(h, current));
		}
		finally {
			applying.set(prev);
		}
	}

	private void installHeaderColumnListener(JTableHeader h) {
		if (!headerColumnListeners.add(h)) {
			return;
		}
		TableColumnModel cm = h.getColumnModel();
		if (cm == null) {
			return;
		}
		cm.addColumnModelListener(new TableColumnModelListener() {
			@Override
			public void columnAdded(TableColumnModelEvent e) {
				scheduleHeaderRefresh(h);
			}

			@Override
			public void columnRemoved(TableColumnModelEvent e) {
				scheduleHeaderRefresh(h);
			}

			@Override
			public void columnMoved(TableColumnModelEvent e) {
				scheduleHeaderRefresh(h);
			}

			@Override
			public void columnMarginChanged(ChangeEvent e) {
			}

			@Override
			public void columnSelectionChanged(ListSelectionEvent e) {
			}
		});
	}

	private void scheduleHeaderRefresh(JTableHeader h) {
		if (!engine.isEnabled()) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			if (h != null && engine.isEnabled()) {
				translateHeader(h, true);
			}
		});
	}

	private void translateHeader(JTableHeader h, boolean recordMissing) {
		TableColumnModel cm = h.getColumnModel();
		if (cm == null) {
			return;
		}
		int count = cm.getColumnCount();
		for (int i = 0; i < count; i++) {
			TableColumn col = cm.getColumn(i);
			installHeaderRenderer(h, col);
			Object hv = col.getHeaderValue();
			if (hv instanceof String) {
				String cur = (String) hv;
				if (!cur.isEmpty()) {
					// Record missing header strings without mutating header values;
					// the renderer wrapper translates only the visible display text.
					List<String> ctx = contextsFor(h, cur);
					ctx.add("header:" + cur);
					engine.translate(cur, ctx, true, recordMissing);
				}
			}
		}
		if (recordMissing) {
			captureHeaderTooltips(h, cm, count);
		}
		h.repaint();
	}

	/**
	 * Captures dynamic table-header hover tooltips (including GTableHeader's
	 * getToolTipText(MouseEvent) descriptions and row-type suffixes). These are not visible
	 * through the no-argument getToolTipText(), so the missing-export scan synthesizes a
	 * mouse position at each column center and translates/records the returned tooltip.
	 */
	private void captureHeaderTooltips(JTableHeader h, TableColumnModel cm, int count) {
		if (!config.isTranslateTooltips() || !engine.isEnabled()) {
			return;
		}
		int headerHeight = Math.max(1, h.getHeight());
		for (int i = 0; i < count; i++) {
			TableColumn col = cm.getColumn(i);
			Rectangle r;
			try {
				r = h.getHeaderRect(i);
			}
			catch (Throwable t) {
				continue;
			}
			int x = r.x + Math.max(1, r.width / 2);
			int y = Math.min(headerHeight - 1, r.y + Math.max(1, r.height / 2));
			MouseEvent me = new MouseEvent(h, MouseEvent.MOUSE_MOVED,
				System.currentTimeMillis(), 0, x, y, 0, false, MouseEvent.NOBUTTON);
			String tip = null;
			try {
				tip = h.getToolTipText(me);
			}
			catch (Throwable t) {
				// Some dynamic tooltip implementations assume a live mouse context.
			}
			if (tip == null || tip.isBlank()) {
				continue;
			}
			Object hv = col.getHeaderValue();
			List<String> ctx = contextsFor(h, tip);
			ctx.add("header:" + (hv == null ? "" : hv.toString()));
			ctx.add("tooltip:header");
			engine.translate(tip, ctx, true, true);
		}
	}

	private static Field findHeaderInnerField(Class<?> cls) {
		synchronized (HEADER_INNER_FIELDS) {
			if (HEADER_INNER_FIELDS.containsKey(cls)) {
				return HEADER_INNER_FIELDS.get(cls);
			}
			Field f = null;
			try {
				f = cls.getDeclaredField("rendererComponent");
				f.setAccessible(true);
			}
			catch (Exception ignored) {
				// Not a GTableHeaderRenderer-like wrapper.
			}
			HEADER_INNER_FIELDS.put(cls, f);
			return f;
		}
	}

	private static Component headerDisplayComponent(Component comp) {
		if (comp == null) {
			return null;
		}
		if ("GTableHeaderRenderer".equals(comp.getClass().getSimpleName())) {
			Field f = findHeaderInnerField(comp.getClass());
			if (f != null) {
				try {
					Object inner = f.get(comp);
					if (inner instanceof Component) {
						return (Component) inner;
					}
				}
				catch (Exception ignored) {
					// Fall back to the returned component.
				}
			}
		}
		return comp;
	}

	private void translateHeaderComponent(JTableHeader header, Component comp, Object value) {
		if (!engine.isEnabled() || comp == null) {
			return;
		}
		Component target = headerDisplayComponent(comp);
		String text = null;
		if (target instanceof JLabel) {
			text = ((JLabel) target).getText();
		}
		else if (target instanceof AbstractButton) {
			text = ((AbstractButton) target).getText();
		}
		if ((text == null || text.isEmpty()) && value != null) {
			text = value.toString();
		}
		if (text == null || text.isEmpty()) {
			return;
		}
		List<String> ctx = contextsFor(header, text);
		ctx.add("header:" + text);
		String translated = engine.translate(text, ctx, true, false);
		if (translated == null || translated.equals(text)) {
			return;
		}
		if (target instanceof JLabel) {
			((JLabel) target).setText(translated);
		}
		else if (target instanceof AbstractButton) {
			((AbstractButton) target).setText(translated);
		}
	}

	/**
	 * Wraps a column header renderer so only its displayed text is translated.  The
	 * TableColumn header value and table model values stay untouched, which is important for
	 * tables whose variable-column display names or model identifiers are used by Ghidra code.
	 */
	private final class TranslatingHeaderRenderer implements TableCellRenderer {
		private final JTableHeader header;
		private final TableCellRenderer delegate;

		TranslatingHeaderRenderer(JTableHeader header, TableCellRenderer delegate) {
			this.header = header;
			this.delegate = delegate;
		}

		@Override
		public Component getTableCellRendererComponent(JTable table, Object value,
				boolean isSelected, boolean hasFocus, int row, int column) {
			TableCellRenderer r = delegate != null ? delegate : header.getDefaultRenderer();
			if (r == null) {
				return null;
			}
			Component comp = r.getTableCellRendererComponent(table, value, isSelected, hasFocus,
				row, column);
			translateHeaderComponent(header, comp, value);
			return comp;
		}
	}

	// ------------------------------------------------------------------
	// Revert
	// ------------------------------------------------------------------

	private void revertAllOnEdt() {
		synchronized (pendingProps) {
			pendingProps.clear();
		}
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			for (Map.Entry<Component, CompState> e : new ArrayList<>(states.entrySet())) {
				Component c = e.getKey();
				CompState st = e.getValue();
				if (c == null || st == null) {
					continue;
				}
				if (st.textApplied != null) {
					String cur = getText(c);
					if (st.textApplied.equals(cur) && st.textOrig != null) {
						setTextRaw(c, st.textOrig);
					}
				}
				st.textApplied = null;
				st.textAttempted = null;

				if (st.tipApplied != null && c instanceof JComponent) {
					JComponent jc = (JComponent) c;
					if (st.tipApplied.equals(jc.getToolTipText()) && st.tipOrig != null) {
						jc.setToolTipText(st.tipOrig);
					}
				}
				st.tipApplied = null;
				st.tipAttempted = null;

				if (st.tipCompApplied != null && c instanceof JToolTip) {
					JToolTip jt = (JToolTip) c;
					if (st.tipCompApplied.equals(jt.getTipText()) && st.tipCompOrig != null) {
						jt.setTipText(st.tipCompOrig);
					}
				}
				st.tipCompApplied = null;
				st.tipCompAttempted = null;
				st.tipCompOrig = null;

				if (st.titleApplied != null && st.titleOrig != null) {
					if (c instanceof Window) {
						Window w = (Window) c;
						if (st.titleApplied.equals(windowTitle(w))) {
							setWindowTitleRaw(w, st.titleOrig);
						}
					}
					else if (c instanceof JInternalFrame) {
						JInternalFrame f = (JInternalFrame) c;
						if (st.titleApplied.equals(f.getTitle())) {
							f.setTitle(st.titleOrig);
						}
					}
				}
				st.titleApplied = null;
				st.titleAttempted = null;

				if (c instanceof JTabbedPane) {
					JTabbedPane tp = (JTabbedPane) c;
					for (Map.Entry<Integer, JLabel> te : new ArrayList<>(
						st.tabLabels.entrySet())) {
						int i = te.getKey();
						if (i < tp.getTabCount() && tp.getTabComponentAt(i) == te.getValue()) {
							tp.setTabComponentAt(i, null);
						}
					}
					st.tabLabels.clear();
				}
				st.tabApplied.clear();
				st.tabAttempted.clear();

				if (c instanceof JTableHeader) {
					JTableHeader h = (JTableHeader) c;
					TableColumnModel cm = h.getColumnModel();
					for (Map.Entry<Integer, String> he : new ArrayList<>(
						st.headApplied.entrySet())) {
						int i = he.getKey();
						String applied = he.getValue();
						if (i < cm.getColumnCount()) {
							TableColumn col = cm.getColumn(i);
							if (applied.equals(col.getHeaderValue()) &&
								st.headOrig.containsKey(i)) {
								col.setHeaderValue(st.headOrig.get(i));
							}
						}
					}
				}
				st.headApplied.clear();
				st.headAttempted.clear();
			}
			for (Map.Entry<TitledBorder, String[]> be : new ArrayList<>(
				borderStates.entrySet())) {
				TitledBorder tb = be.getKey();
				String[] bs = be.getValue();
				if (tb != null && bs != null && bs[0] != null && bs[1] != null &&
					bs[1].equals(tb.getTitle())) {
					tb.setTitle(bs[0]);
				}
			}
			borderStates.clear();
			for (Map.Entry<JMenu, MenuItemUI> we : new ArrayList<>(
				windowMenuUIs.entrySet())) {
				JMenu menu = we.getKey();
				MenuItemUI orig = we.getValue();
				if (menu != null && orig != null && menu.getUI() instanceof WindowMenuUI) {
					menu.setUI(orig);
					menu.repaint();
				}
			}
			windowMenuUIs.clear();
			for (Map.Entry<JComboBox<?>, ListCellRenderer<?>> ce : new ArrayList<>(
				comboRenderers.entrySet())) {
				JComboBox<?> combo = ce.getKey();
				if (combo != null && combo.getRenderer() instanceof TranslatingComboRenderer) {
					@SuppressWarnings("unchecked")
					ListCellRenderer<Object> orig = (ListCellRenderer<Object>) ce.getValue();
					combo.setRenderer(orig);
					combo.repaint();
				}
			}
			comboRenderers.clear();
			for (Map.Entry<JList<?>, ListCellRenderer<?>> le : new ArrayList<>(
				listRenderers.entrySet())) {
				JList<?> list = le.getKey();
				if (list != null && list.getCellRenderer() instanceof TranslatingListRenderer) {
					@SuppressWarnings("unchecked")
					ListCellRenderer<Object> orig = (ListCellRenderer<Object>) le.getValue();
					list.setCellRenderer(orig);
					list.repaint();
				}
			}
			listRenderers.clear();
			for (Map.Entry<JTree, TreeCellRenderer> te : new ArrayList<>(
				treeRenderers.entrySet())) {
				JTree tree = te.getKey();
				if (tree != null && tree.getCellRenderer() instanceof TranslatingTreeRenderer) {
					tree.setCellRenderer(te.getValue());
					tree.repaint();
				}
			}
			treeRenderers.clear();
			for (Map.Entry<JTableHeader, Map<TableColumn, TableCellRenderer>> he : new ArrayList<>(
				headerRenderers.entrySet())) {
				JTableHeader header = he.getKey();
				Map<TableColumn, TableCellRenderer> map = he.getValue();
				if (map != null) {
					for (Map.Entry<TableColumn, TableCellRenderer> ce : new ArrayList<>(
						map.entrySet())) {
						TableColumn col = ce.getKey();
						if (col != null &&
							col.getHeaderRenderer() instanceof TranslatingHeaderRenderer) {
							col.setHeaderRenderer(ce.getValue());
						}
					}
				}
				if (header != null) {
					header.repaint();
				}
			}
			headerRenderers.clear();
			headerColumnListeners.clear();
			for (Component fhc : new ArrayList<>(fieldHeaderLabels.keySet())) {
				if (fhc != null) {
					fhc.repaint();
				}
			}
		}
		finally {
			applying.set(prev);
		}
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	private CompState state(Component c) {
		CompState st = states.get(c);
		if (st == null) {
			st = new CompState();
			states.put(c, st);
		}
		return st;
	}

	private void installListeners(Component c) {
		if (!(c instanceof JComponent) && !(c instanceof Window)) {
			return;
		}
		CompState st = state(c);
		if (st.listeners) {
			return;
		}
		st.listeners = true;
		c.addPropertyChangeListener(propertyListener);
	}

	private void attachListenersRecursively(Component c) {
		if (c == null) {
			return;
		}
		if (isFieldHeaderComp(c)) {
			installFieldHeaderLabel(c);
			return;
		}
		if (isFieldHeader(c)) {
			scanComponent(c, false);
			return;
		}
		if (c instanceof JToolTip) {
			state(c);
			installListeners(c);
			return;
		}
		if (c instanceof JTable) {
			state(c);
			JTableHeader header = ((JTable) c).getTableHeader();
			if (header != null) {
				attachListenersRecursively(header);
			}
			return;
		}
		if (c instanceof JTableHeader) {
			state(c);
			installListeners(c);
			installHeaderColumnListener((JTableHeader) c);
			return;
		}
		if (isBlacklisted(c)) {
			attachHeaderListenersInBlacklisted(c);
			return;
		}
		state(c);
		if (c instanceof JTree) {
			installTreeRenderer((JTree) c);
			return;
		}
		if (c instanceof JList) {
			state(c);
			installListeners(c);
			installListRenderer((JList<?>) c);
			return;
		}
		if (c instanceof JEditorPane || c instanceof JTextPane) {
			JTextComponent tc = (JTextComponent) c;
			state(c);
			installListeners(c);
			if (shouldTranslateTextPane(tc)) {
				installTextDocumentListener(tc);
			}
			return;
		}
		installListeners(c);
		if (c instanceof JTextComponent) {
			return;
		}
		if (c instanceof JMenu) {
			for (Component item : ((JMenu) c).getMenuComponents()) {
				attachListenersRecursively(item);
			}
		}
		if (c instanceof Container) {
			for (Component child : ((Container) c).getComponents()) {
				attachListenersRecursively(child);
			}
		}
	}

	private static boolean isFieldHeader(Component c) {
		if (c == null) {
			return false;
		}
		return "FieldHeader".equals(c.getClass().getSimpleName());
	}

	private static boolean isFieldHeaderComp(Component c) {
		if (c == null) {
			return false;
		}
		return "FieldHeaderComp".equals(c.getClass().getSimpleName());
	}

	private void scanFieldHeaders(Component c) {
		if (c == null) {
			return;
		}
		if (isFieldHeaderComp(c)) {
			installFieldHeaderLabel(c);
			return;
		}
		if (isFieldHeader(c)) {
			scanComponent(c, true);
			return;
		}
		if (c instanceof JTextComponent || c instanceof JTree || c instanceof JTable ||
			c instanceof JList) {
			return;
		}
		if (c instanceof Container) {
			for (Component child : ((Container) c).getComponents()) {
				scanFieldHeaders(child);
			}
		}
	}

	private void installFieldHeaderLabel(Component comp) {
		if (fieldHeaderLabels.containsKey(comp)) {
			return;
		}
		try {
			Field f = findDeclaredField(comp.getClass(), "label");
			if (f == null) {
				return;
			}
			f.setAccessible(true);
			Object current = f.get(comp);
			if (!(current instanceof JLabel)) {
				return;
			}
			JLabel orig = (JLabel) current;
			if (orig instanceof FieldHeaderTranslatingLabel) {
				return;
			}
			FieldHeaderTranslatingLabel wrapped = new FieldHeaderTranslatingLabel();
			wrapped.setOpaque(orig.isOpaque());
			wrapped.setHorizontalAlignment(orig.getHorizontalAlignment());
			wrapped.setVerticalAlignment(orig.getVerticalAlignment());
			wrapped.setBorder(orig.getBorder());
			wrapped.setFont(orig.getFont());
			wrapped.setEnabled(orig.isEnabled());
			wrapped.setBackground(orig.getBackground());
			wrapped.setForeground(orig.getForeground());
			wrapped.setIcon(orig.getIcon());
			wrapped.setText("");
			f.set(comp, wrapped);
			fieldHeaderLabels.put(comp, orig);
			comp.repaint();
		}
		catch (Throwable t) {
			// ignore components whose implementation changed
		}
	}

	private static Field findDeclaredField(Class<?> type, String name) {
		for (Class<?> cur = type; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
			try {
				return cur.getDeclaredField(name);
			}
			catch (NoSuchFieldException e) {
				// try superclass
			}
		}
		return null;
	}

	private final class FieldHeaderTranslatingLabel extends GDLabel {
		private static final long serialVersionUID = 1L;

		FieldHeaderTranslatingLabel() {
			super("");
		}

		@Override
		public void setText(String text) {
			if (text == null || text.isEmpty()) {
				super.setText(text);
				return;
			}
			String translated = engine.translate(text, Collections.singletonList("Field Header"),
				true, false);
			super.setText(translated == null ? text : translated);
		}
	}

	private static boolean isBlacklisted(Component c) {
		int guard = 0;
		for (Component cur = c; cur != null && guard++ < 100; cur = cur.getParent()) {
			String name = cur.getClass().getSimpleName();
			for (String token : BLACKLIST_CLASS_TOKENS) {
				if (name.contains(token)) {
					return true;
				}
			}
		}
		return false;
	}

	private static String getText(Component c) {
		if (c instanceof JLabel) {
			return ((JLabel) c).getText();
		}
		if (c instanceof AbstractButton) {
			return ((AbstractButton) c).getText();
		}
		if (c instanceof JTextArea) {
			return ((JTextArea) c).getText();
		}
		if (c instanceof JTextField) {
			return ((JTextField) c).getText();
		}
		if (c instanceof JEditorPane) {
			return ((JEditorPane) c).getText();
		}
		if (c instanceof JTextPane) {
			return ((JTextPane) c).getText();
		}
		return null;
	}

	private void setTextRaw(Component c, String text) {
		if (text == null) {
			return;
		}
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			if (c instanceof JLabel) {
				if (isImmutableLabel(c)) {
					setLabelTextUnsafe((JLabel) c, text);
				}
				else {
					((JLabel) c).setText(text);
				}
			}
			else if (c instanceof AbstractButton) {
				((AbstractButton) c).setText(text);
			}
			else if (c instanceof JTextArea) {
				((JTextArea) c).setText(text);
			}
			else if (c instanceof JTextField) {
				((JTextField) c).setText(text);
			}
			else if (c instanceof JEditorPane) {
				((JEditorPane) c).setText(text);
			}
			else if (c instanceof JTextPane) {
				((JTextPane) c).setText(text);
			}
		}
		finally {
			applying.set(prev);
		}
	}

	/**
	 * Ghidra's GLabel/GHtmlLabel are immutable: their {@code setText} only logs a warning and
	 * returns.  Write the JLabel text field directly so the label can be localized.
	 */
	private static boolean isImmutableLabel(Component c) {
		return c instanceof GLabel || c instanceof AbstractHtmlLabel;
	}

	private static void setLabelTextUnsafe(JLabel label, String text) {
		if (UNSAFE == null || JLABEL_TEXT_OFFSET < 0) {
			return;
		}
		String stored = text;
		boolean html = false;
		if (label instanceof AbstractHtmlLabel) {
			String lower = stored == null ? "" : stored.toLowerCase(Locale.ROOT);
			if (lower.startsWith("<html>")) {
				stored = stored.substring("<html>".length());
				html = true;
			}
		}
		UNSAFE.putObject(label, JLABEL_TEXT_OFFSET, stored);
		if (label instanceof AbstractHtmlLabel) {
			try {
				if (HTML_IS_HTML != null) {
					HTML_IS_HTML.setBoolean(label, html);
				}
				if (HTML_UPDATE_VIEW != null) {
					HTML_UPDATE_VIEW.invoke(label);
				}
			}
			catch (Throwable t) {
				// ignore: label still shows the updated plain text
			}
		}
		label.revalidate();
		label.repaint();
	}

	private static String windowTitle(Window w) {
		if (w instanceof Frame) {
			return ((Frame) w).getTitle();
		}
		if (w instanceof Dialog) {
			return ((Dialog) w).getTitle();
		}
		return null;
	}

	private void setWindowTitleRaw(Window w, String title) {
		if (title == null) {
			return;
		}
		Boolean prev = applying.get();
		applying.set(Boolean.TRUE);
		try {
			if (w instanceof Frame) {
				((Frame) w).setTitle(title);
			}
			else if (w instanceof Dialog) {
				((Dialog) w).setTitle(title);
			}
		}
		finally {
			applying.set(prev);
		}
	}

	private List<String> contextsFor(Component c, String origText) {
		List<String> ctx = new ArrayList<>(4);
		if (c instanceof JMenuItem) {
			ctx.add(menuPath((JMenuItem) c, origText));
		}
		Window w = windowFor(c);
		if (w != null) {
			String title = windowTitle(w);
			if (title != null && !title.isEmpty()) {
				ctx.add("title:" + title);
			}
			ctx.add("win:" + w.getClass().getSimpleName());
		}
		ctx.add("class:" + c.getClass().getSimpleName());
		return ctx;
	}

	private String menuPath(JMenuItem item, String ownOriginal) {
		List<String> parts = new ArrayList<>();
		parts.add(ownOriginal == null ? item.getText() : ownOriginal);
		Component cur = item.getParent();
		int guard = 0;
		while (cur != null && guard++ < 50) {
			if (cur instanceof JPopupMenu) {
				Component invoker = ((JPopupMenu) cur).getInvoker();
				if (invoker instanceof JMenu) {
					JMenu m = (JMenu) invoker;
					parts.add(0, originalTextOf(m));
					cur = m.getParent();
					continue;
				}
				cur = cur.getParent();
			}
			else if (cur instanceof JMenuBar) {
				break;
			}
			else {
				cur = cur.getParent();
			}
		}
		return "menu:" + String.join(">", parts);
	}

	private String originalTextOf(JMenu m) {
		CompState st = states.get(m);
		if (st != null && st.textOrig != null) {
			return st.textOrig;
		}
		return m.getText() == null ? "" : m.getText();
	}

	private static Window windowFor(Component c) {
		Component cur = c;
		int guard = 0;
		while (cur != null && guard++ < 100) {
			if (cur instanceof Window) {
				return (Window) cur;
			}
			if (cur instanceof JPopupMenu) {
				Component invoker = ((JPopupMenu) cur).getInvoker();
				if (invoker != null && invoker != cur) {
					cur = invoker;
					continue;
				}
			}
			cur = cur.getParent();
		}
		return null;
	}
}
