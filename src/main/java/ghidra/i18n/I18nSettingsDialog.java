/* ###
 * Ghidra I18n extension
 */
package ghidra.i18n;

import java.awt.*;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

import docking.DialogComponentProvider;
import ghidra.i18n.I18nManager.LocaleInfo;

/**
 * Settings dialog for the Ghidra I18n extension.
 */
public class I18nSettingsDialog extends DialogComponentProvider {

	private final I18nManager mgr;
	private final JCheckBox enabledBox;
	private final JCheckBox tooltipsBox;
	private final JCheckBox bordersBox;
	private final JCheckBox collectBox;
	private final JComboBox<LocaleInfo> localeBox;

	public I18nSettingsDialog(I18nManager mgr) {
		super("Ghidra I18n Settings", true);
		this.mgr = mgr;

		enabledBox = new JCheckBox("Enable runtime translation", mgr.getConfig().isEnabled());
		tooltipsBox =
			new JCheckBox("Translate tooltips", mgr.getConfig().isTranslateTooltips());
		bordersBox = new JCheckBox("Translate titled borders", mgr.getConfig().isTranslateBorders());
		collectBox =
			new JCheckBox("Collect untranslated strings", mgr.getConfig().isCollectMissing());

		LocaleInfo[] locales = mgr.availableLocales().toArray(new LocaleInfo[0]);
		localeBox = new JComboBox<>(locales);
		String current = mgr.getConfig().getLocale();
		for (int i = 0; i < locales.length; i++) {
			if (locales[i].code != null && locales[i].code.equals(current)) {
				localeBox.setSelectedIndex(i);
				break;
			}
		}

		JPanel panel = new JPanel(new GridBagLayout());
		panel.setBorder(new EmptyBorder(12, 12, 12, 12));
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(4, 4, 4, 4);
		gbc.anchor = GridBagConstraints.WEST;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		gbc.gridx = 0;
		gbc.gridy = 0;
		gbc.weightx = 1;

		panel.add(enabledBox, gbc);
		gbc.gridy++;
		panel.add(tooltipsBox, gbc);
		gbc.gridy++;
		panel.add(bordersBox, gbc);
		gbc.gridy++;
		panel.add(collectBox, gbc);

		gbc.gridy++;
		gbc.insets = new Insets(12, 4, 4, 4);
		panel.add(new JLabel("Language / locale:"), gbc);
		gbc.gridy++;
		gbc.insets = new Insets(4, 4, 4, 4);
		panel.add(localeBox, gbc);

		gbc.gridy++;
		gbc.insets = new Insets(12, 4, 4, 4);
		gbc.weighty = 1;
		gbc.anchor = GridBagConstraints.NORTHWEST;
		JLabel hint = new JLabel(
			"<html>Language packs are loaded from the extension data directory and from<br>" +
				"&lt;user settings&gt;/i18n/packs/. Place a JSON file there to override or add a locale.</html>");
		panel.add(hint, gbc);

		addWorkPanel(panel);
		addOKButton();
		addCancelButton();
		setPreferredSize(480, 300);
	}

	@Override
	protected void okCallback() {
		LocaleInfo sel = (LocaleInfo) localeBox.getSelectedItem();
		mgr.applySettings(enabledBox.isSelected(), sel == null ? null : sel.code,
			tooltipsBox.isSelected(), bordersBox.isSelected(), collectBox.isSelected());
		close();
	}

	@Override
	protected void cancelCallback() {
		close();
	}
}
