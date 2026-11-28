/*
 * Java ATK Wrapper for GNOME
 * Copyright (C) 2026 JetBrains s.r.o.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this library; if not, see <https://www.gnu.org/licenses/>.
 */

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import javax.accessibility.AccessibleContext;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.LayoutFocusTraversalPolicy;
import javax.swing.SwingUtilities;

/**
 * The Swing application of the AT-SPI integration tests in {@code tests/atspi/}. The tests start it with the
 * wrapper as its assistive technology and look at it through the AT-SPI bus. It knows nothing about the wrapper:
 * the JDK loads the wrapper from {@code javax.accessibility.assistive_technologies}, as in production. Only
 * {@link #lateWrapper()} creates the wrapper itself.
 * <p>
 * The tests find the window by {@link #FRAME_TITLE} and the components by their names, so a change of a name here
 * needs the same change in {@code conftest.py}, {@code test_atspi.py} or {@code test_orca.py}.
 */
public final class AtspiTestApp {

    static final String FRAME_TITLE = "ATK wrapper test";

    /**
     * "A", an emoji outside the BMP (U+1F600) and "B". The emoji is one character for ATK and two {@code char}s
     * of a Java {@code String}, so every Swing index after it differs from the ATK offset.
     */
    static final String UNICODE_TEXT = "A\uD83D\uDE00B";
    static final String UNICODE_TEXT_FIELD_NAME = "Unicode text";

    /** The label of the combo box, which gives the combo box its name, and its selected item, the second of three. */
    static final String COMBO_BOX_LABEL = "Size:";
    static final String COMBO_BOX_SELECTED_ITEM = "Medium";

    /**
     * The confirmation dialog, see {@link #confirmationDialog}: the button of the test window that opens it, its
     * title, its message, its check box and its buttons. The message has no word of a button or of the title, so
     * that a test can tell in the speech of a screen reader which of them it hears.
     */
    static final String SHOW_DIALOG_BUTTON = "Show dialog";
    static final String DIALOG_TITLE = "Accessibility Support";
    static final String DIALOG_MESSAGE = "Assistive tools detected. Do you want support for them?";
    static final String DIALOG_CHECK_BOX = "Optimize behavior for screen readers";
    static final String DIALOG_ENABLE_BUTTON = "Enable";
    static final String DIALOG_CANCEL_BUTTON = "Cancel";

    /** The argument that makes the application run {@link #lateWrapper()} and not show the test window. */
    static final String LATE_WRAPPER = "late-wrapper";
    private static final String ASSISTIVE_TECHNOLOGIES_PROPERTY = "javax.accessibility.assistive_technologies";
    private static final String WRAPPER_CLASS = "org.GNOME.Accessibility.AtkWrapper";

    /** The argument that makes the application run {@link #exitAfterDialog()} and not show the test window. */
    static final String EXIT_AFTER_DIALOG = "exit-after-dialog";
    static final String EXIT_TEST_DIALOG_TITLE = "Exit test dialog";
    /** Printed before the exit when the garbage collector released the dialog. */
    static final String DIALOG_RELEASED_MESSAGE = "AtspiTestApp: the garbage collector released the dialog";

    /** The argument that makes the application run {@link #dialogOnly()} and not show the test window. */
    static final String DIALOG_ONLY = "dialog-only";
    static final String FIRST_DIALOG_TITLE = "First dialog";
    static final String FIRST_DIALOG_BUTTON = "Continue";

    private AtspiTestApp() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals(EXIT_AFTER_DIALOG)) {
            exitAfterDialog();
            return;
        }
        if (args.length > 0 && args[0].equals(LATE_WRAPPER)) {
            lateWrapper();
            return;
        }
        if (args.length > 0 && args[0].equals(DIALOG_ONLY)) {
            dialogOnly();
            return;
        }
        SwingUtilities.invokeLater(() -> {
            JPanel panel = new JPanel();
            panel.add(new JButton("First"));

            // A text with a character outside the BMP, for the text offsets of test_atspi.py.
            JTextField unicodeField = new JTextField(UNICODE_TEXT, 10);
            unicodeField.getAccessibleContext().setAccessibleName(UNICODE_TEXT_FIELD_NAME);
            panel.add(unicodeField);

            // A labeled combo box whose selected item is not the first one, for the selected item of test_orca.py.
            JComboBox<String> sizeComboBox = new JComboBox<>(new String[] {"Small", COMBO_BOX_SELECTED_ITEM, "Large"});
            sizeComboBox.setSelectedItem(COMBO_BOX_SELECTED_ITEM);
            JLabel sizeLabel = new JLabel(COMBO_BOX_LABEL);
            sizeLabel.setLabelFor(sizeComboBox);
            panel.add(sizeLabel);
            panel.add(sizeComboBox);

            // File -> Open, Recent -> Project: a menu with a submenu, for the keyboard navigation of test_orca.py.
            JMenu recentMenu = new JMenu("Recent");
            recentMenu.add(new JMenuItem("Project"));
            JMenu fileMenu = new JMenu("File");
            fileMenu.add(new JMenuItem("Open"));
            fileMenu.add(recentMenu);
            JMenuBar menuBar = new JMenuBar();
            menuBar.add(fileMenu);

            JFrame frame = new JFrame(FRAME_TITLE);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setJMenuBar(menuBar);
            frame.setContentPane(panel);

            // Opens the confirmation dialog, for the dialog tests of test_atspi.py and test_orca.py. It is the
            // last component of the window: the tests give it the focus, they do not reach it with the Tab key.
            JButton showDialogButton = new JButton(SHOW_DIALOG_BUTTON);
            showDialogButton.addActionListener(event -> confirmationDialog(frame).setVisible(true));
            panel.add(showDialogButton);

            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }

    /**
     * Builds a modal dialog with the parts of the dialog that an IDE shows at its first start with a screen
     * reader: a title, a message in a label, a check box, and the buttons {@link #DIALOG_ENABLE_BUTTON}, which has
     * the focus when the dialog opens, and {@link #DIALOG_CANCEL_BUTTON}. A button and the key Escape close it.
     * <p>
     * The Tab key goes from the buttons to the message and then to the check box. Swing leaves a label out of
     * the Tab order, and an application can put a text into it for the user of a screen reader.
     */
    private static JDialog confirmationDialog(Frame owner) {
        JDialog dialog = new JDialog(owner, DIALOG_TITLE, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JLabel message = new JLabel(DIALOG_MESSAGE);
        JPanel messagePanel = new JPanel(new BorderLayout());
        messagePanel.add(message, BorderLayout.NORTH);
        messagePanel.add(new JCheckBox(DIALOG_CHECK_BOX, true), BorderLayout.SOUTH);

        JButton enableButton = new JButton(DIALOG_ENABLE_BUTTON);
        enableButton.addActionListener(event -> dialog.dispose());
        JButton cancelButton = new JButton(DIALOG_CANCEL_BUTTON);
        cancelButton.addActionListener(event -> dialog.dispose());
        JPanel buttonPanel = new JPanel();
        buttonPanel.add(enableButton);
        buttonPanel.add(cancelButton);

        dialog.add(messagePanel, BorderLayout.CENTER);
        dialog.add(buttonPanel, BorderLayout.SOUTH);
        dialog.getRootPane().setDefaultButton(enableButton);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setFocusTraversalPolicy(new LayoutFocusTraversalPolicy() {
            @Override
            protected boolean accept(Component component) {
                return component == message || super.accept(component);
            }

            @Override
            public Component getDefaultComponent(Container container) {
                return enableButton;
            }
        });
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        return dialog;
    }

    /**
     * Creates the wrapper after AWT started, shows the confirmation dialog as the first window, and exits when
     * the dialog closes. The test starts the JVM without {@code javax.accessibility.assistive_technologies}.
     * <p>
     * This is an IDE at its first start with a screen reader: the wrapper is not in its VM options yet, so it
     * sets the property and creates the wrapper by its class name, and then asks the user in a dialog.
     */
    private static void lateWrapper() throws Exception {
        // AWT and its event dispatch thread run before the wrapper exists.
        Toolkit.getDefaultToolkit();
        SwingUtilities.invokeAndWait(() -> { });

        System.setProperty(ASSISTIVE_TECHNOLOGIES_PROPERTY, WRAPPER_CLASS);
        Class.forName(WRAPPER_CLASS, false, ClassLoader.getSystemClassLoader()).getConstructor().newInstance();

        SwingUtilities.invokeAndWait(() -> confirmationDialog(null).setVisible(true));
        System.exit(0);
    }

    /**
     * Opens a dialog of a window, closes it when the test closes the standard input, and exits when the garbage
     * collector released the dialog. The exit code is 0.
     * <p>
     * This is an application that exits soon after a dialog, as an IDE does after the confirmation of the exit.
     * A shutdown hook takes a second, as the hooks of an IDE take time: the wrapper cleans up on its own thread
     * after the shutdown started, and the JVM must still be alive then.
     */
    private static void exitAfterDialog() throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                // The JVM exits anyway.
            }
        }));

        JDialog[] dialog = new JDialog[1];
        List<WeakReference<AccessibleContext>> dialogContext = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            // A window with a dialog of its own, as in an IDE. The window stays open until the exit.
            JFrame owner = new JFrame("Exit test window");
            owner.add(new JButton("Owner"));
            owner.pack();
            owner.setVisible(true);

            dialog[0] = new JDialog(owner, EXIT_TEST_DIALOG_TITLE);
            dialog[0].add(new JButton("Close"));
            dialog[0].pack();
            dialog[0].setVisible(true);
            dialogContext.add(new WeakReference<>(dialog[0].getAccessibleContext()));
        });

        // The test closes the standard input when the event of the open dialog reached it.
        while (System.in.read() != -1) {
            // Skip what the test wrote.
        }

        SwingUtilities.invokeAndWait(() -> dialog[0].dispose());
        dialog[0] = null;
        for (int attempt = 0; attempt < 50 && dialogContext.get(0).get() != null; attempt++) {
            System.gc();
            Thread.sleep(100);
        }
        if (dialogContext.get(0).get() == null) {
            // The wrapper releases the native object of a collected context on its disposer and GLib threads.
            Thread.sleep(500);
            System.out.println(DIALOG_RELEASED_MESSAGE);
        }
        System.exit(0);
    }

    /**
     * Shows a dialog without an owner as the only window, with the focus on its button, and exits when the test
     * closes the standard input.
     * <p>
     * This is an application that starts with a dialog, as an IDE does with the wizard of its first start.
     */
    private static void dialogOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JDialog dialog = new JDialog((JFrame) null, FIRST_DIALOG_TITLE);
            dialog.add(new JButton(FIRST_DIALOG_BUTTON));
            dialog.pack();
            dialog.setLocationRelativeTo(null);
            dialog.setVisible(true);
        });

        while (System.in.read() != -1) {
            // Skip what the test wrote.
        }
        System.exit(0);
    }
}
