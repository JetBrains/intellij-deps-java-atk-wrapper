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
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import javax.accessibility.Accessible;
import javax.accessibility.AccessibleContext;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.LayoutFocusTraversalPolicy;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;

/**
 * The Swing application of the AT-SPI integration tests in {@code tests/atspi/}. The tests start it with the
 * wrapper as its assistive technology and look at it through the AT-SPI bus. It knows nothing about the wrapper:
 * the JDK loads the wrapper from {@code javax.accessibility.assistive_technologies}, as in production. Only
 * {@link #lateWrapper()} creates the wrapper itself, and only {@link #announce} and
 * {@link #handleBackSpaceInEditor} call methods of it.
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

    /**
     * Two words around an emoji outside the BMP (U+1F600): "Hi", a space, the emoji, a space and "there". The
     * text tests of test_atspi.py read it in characters, words and selections and never change it.
     */
    static final String EMOJI_WORDS_TEXT = "Hi \uD83D\uDE00 there";
    static final String EMOJI_WORDS_FIELD_NAME = "Emoji words";

    /** The text of the field that the editing test of test_atspi.py changes through AT-SPI and restores. */
    static final String EMOJI_EDIT_TEXT = "AB";
    static final String EMOJI_EDIT_FIELD_NAME = "Emoji edit";

    /**
     * The text and the accessible description of a button with an emoji outside the BMP (U+1F4C2) at their end.
     */
    static final String EMOJI_BUTTON = "Open \uD83D\uDCC2";
    static final String EMOJI_BUTTON_DESCRIPTION = "Opens a folder \uD83D\uDCC2";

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

    /**
     * Two dialogs of which the second one opens when the first one closes, see {@link #askTwoQuestions}: the
     * button of the test window that opens the first dialog, and the title and the button of each dialog. No
     * name is a part of another name of the application.
     */
    static final String ASK_TWO_QUESTIONS_BUTTON = "Ask two questions";
    static final String QUESTION_ONE_TITLE = "Question one";
    static final String QUESTION_ONE_BUTTON = "Answer one";
    static final String QUESTION_TWO_TITLE = "Question two";
    static final String QUESTION_TWO_BUTTON = "Answer two";

    /**
     * The dialog of a group, see {@link #groupDialog}: the button of the test window that opens it, its title,
     * and the name of its panel, which has the focus when the dialog opens. No name is a part of another name of
     * the application.
     */
    static final String SHOW_GROUP_BUTTON = "Show group";
    static final String GROUP_DIALOG_TITLE = "Product";
    static final String GROUP_PANEL_NAME = "Import choices";

    /**
     * The button of the test window that gives the focus to the root pane of the window, and a label of the
     * window that names no component. The label has four words: a screen reader that presents a container by
     * the labels below it can leave out a short one. No word of the label is in another name of the application.
     */
    static final String FOCUS_ROOT_PANE_BUTTON = "Focus root pane";
    static final String WINDOW_NOTE = "Drafts are kept overnight";

    /**
     * The button of the test window that sends two announcements for the assistive technology, see
     * {@link #announce}: first the assertive one, which has an emoji outside the BMP, then the polite one.
     */
    static final String ANNOUNCE_BUTTON = "Announce";
    static final String ASSERTIVE_ANNOUNCEMENT = "Branch restored \uD83D\uDE00";
    static final String POLITE_ANNOUNCEMENT = "Indexing finished";
    /** Printed after the two announcements, with the results of the two calls behind it. */
    static final String ANNOUNCE_RESULT_MESSAGE = "AtspiTestApp: announce returned ";

    /**
     * Two text fields with the same text, for the key echo and the deleted characters of test_orca.py. Swing
     * erases a character of {@link #PLAIN_TEXT_FIELD_NAME} itself. The application handles BackSpace in
     * {@link #EDITOR_TEXT_FIELD_NAME} before Swing does, see {@link #handleBackSpaceInEditor}.
     */
    static final String ERASE_TEXT = "Hey";

    /**
     * The list of the tests of a list that narrows in {@code test_orca.py}, and its rows. The key X puts the next
     * element into the selected row, see {@link #narrowList}. The key Z removes the last row and leaves the
     * selected row as it is, see {@link #shortenList}. The key Q makes the model report a change that leaves
     * the list as it is. No row starts with a letter of these keys: a JList selects the row that starts with a
     * typed letter. No name is a part of another one.
     */
    static final String NARROWING_LIST_NAME = "Narrowing list";
    static final String[] NARROWING_LIST_ROWS = {"apple", "banana", "cherry", "damson"};
    static final String PLAIN_TEXT_FIELD_NAME = "Plain text";
    static final String EDITOR_TEXT_FIELD_NAME = "Editor text";

    /**
     * The read-only HTML pane of the test of a text that gets the focus in {@code test_orca.py}, and the text of
     * its body. The text of the pane starts with the line break of its {@code head} element, and the caret is
     * before it, as in a pane that shows a message and that nobody edited.
     */
    static final String HTML_PANE_NAME = "Read-only HTML";
    static final String HTML_PANE_TEXT = "Copy finished without errors";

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

    /**
     * The argument that makes the application run {@link #twoDialogsOnly()} and not show the test window, and how
     * long the application waits between its two dialogs.
     */
    static final String TWO_DIALOGS_ONLY = "two-dialogs-only";
    private static final int PAUSE_BETWEEN_DIALOGS_MS = 300;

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
        if (args.length > 0 && args[0].equals(TWO_DIALOGS_ONLY)) {
            twoDialogsOnly();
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

            // Opens the confirmation dialog, for the dialog tests of test_atspi.py and test_orca.py. It comes
            // behind the components that the tests reach with the Tab key: the tests give it the focus themselves.
            JButton showDialogButton = new JButton(SHOW_DIALOG_BUTTON);
            showDialogButton.addActionListener(event -> confirmationDialog(frame).setVisible(true));
            panel.add(showDialogButton);

            // Opens two dialogs, one after the other, for the test of a dialog that follows a dialog in
            // test_orca.py. The test gives it the focus itself, as it does for the button above.
            JButton askTwoQuestionsButton = new JButton(ASK_TWO_QUESTIONS_BUTTON);
            askTwoQuestionsButton.addActionListener(event -> askTwoQuestions(frame));
            panel.add(askTwoQuestionsButton);

            // Opens the dialog of a group, for the test of a panel with the focus in test_orca.py. The test gives
            // it the focus itself, as it does for the button above.
            JButton showGroupButton = new JButton(SHOW_GROUP_BUTTON);
            showGroupButton.addActionListener(event -> groupDialog(frame).setVisible(true));
            panel.add(showGroupButton);

            // Sends two announcements, for the announcement test of test_atspi.py. The test gives it the focus
            // itself, as it does for the button above.
            JButton announceButton = new JButton(ANNOUNCE_BUTTON);
            announceButton.addActionListener(event -> announce(announceButton.getAccessibleContext()));
            panel.add(announceButton);

            // The text fields of the tests of Backspace in test_orca.py. They come behind the components that
            // the tests reach with the Tab key: the tests give them the focus themselves.
            JTextField plainField = new JTextField(ERASE_TEXT, 6);
            plainField.getAccessibleContext().setAccessibleName(PLAIN_TEXT_FIELD_NAME);
            panel.add(plainField);
            JTextField editorField = new JTextField(ERASE_TEXT, 6);
            editorField.getAccessibleContext().setAccessibleName(EDITOR_TEXT_FIELD_NAME);
            panel.add(editorField);
            KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(
                    event -> event.getComponent() == editorField && handleBackSpaceInEditor(editorField, event));

            // The list of the test of a list that narrows in test_orca.py. It comes last: the test gives it the
            // focus itself. Its rows are side by side, so it is not higher than the button "First": the focus
            // traversal policy gives the first focus to the highest component of a row.
            DefaultListModel<String> narrowingModel = new DefaultListModel<>();
            for (String row : NARROWING_LIST_ROWS) {
                narrowingModel.addElement(row);
            }
            JList<String> narrowingList = new JList<>(narrowingModel);
            narrowingList.setLayoutOrientation(JList.HORIZONTAL_WRAP);
            narrowingList.setVisibleRowCount(1);
            narrowingList.getAccessibleContext().setAccessibleName(NARROWING_LIST_NAME);
            narrowingList.addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent event) {
                    if (event.getKeyCode() == KeyEvent.VK_X) {
                        narrowList(narrowingList, narrowingModel);
                    } else if (event.getKeyCode() == KeyEvent.VK_Z) {
                        shortenList(narrowingList, narrowingModel);
                    } else if (event.getKeyCode() == KeyEvent.VK_Q) {
                        // A completion list makes its content again for a typed character that leaves the
                        // same items.
                        int last = narrowingModel.getSize() - 1;
                        narrowingModel.set(last, narrowingModel.get(last));
                    }
                }
            });
            panel.add(narrowingList);

            // The read-only HTML pane of the test of a text that gets the focus in test_orca.py. It comes behind
            // the components that the tests reach with the Tab key: the test gives it the focus itself.
            JEditorPane htmlPane = new JEditorPane();
            htmlPane.setContentType("text/html");
            htmlPane.setEditable(false);
            htmlPane.setText("<html><head></head><body>" + HTML_PANE_TEXT + "</body></html>");
            // setText leaves the caret at the end of the text. The test needs it before the line break.
            htmlPane.setCaretPosition(0);
            htmlPane.getAccessibleContext().setAccessibleName(HTML_PANE_NAME);
            panel.add(htmlPane);

            // The text fields of the text tests of test_atspi.py that need a text of their own. They come last:
            // the tests reach them by their names, not with the Tab key.
            JTextField emojiWordsField = new JTextField(EMOJI_WORDS_TEXT, 12);
            emojiWordsField.getAccessibleContext().setAccessibleName(EMOJI_WORDS_FIELD_NAME);
            panel.add(emojiWordsField);
            JTextField emojiEditField = new JTextField(EMOJI_EDIT_TEXT, 6);
            emojiEditField.getAccessibleContext().setAccessibleName(EMOJI_EDIT_FIELD_NAME);
            panel.add(emojiEditField);
            JButton emojiButton = new JButton(EMOJI_BUTTON);
            emojiButton.getAccessibleContext().setAccessibleDescription(EMOJI_BUTTON_DESCRIPTION);
            panel.add(emojiButton);

            // Gives the focus to the root pane of the window, for the test of a root pane with the focus in
            // test_orca.py, and a label of the window that names no component. They come last: the test gives
            // the button the focus itself.
            JButton focusRootPaneButton = new JButton(FOCUS_ROOT_PANE_BUTTON);
            focusRootPaneButton.addActionListener(event -> frame.getRootPane().requestFocusInWindow());
            panel.add(focusRootPaneButton);
            panel.add(new JLabel(WINDOW_NOTE));

            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }

    /**
     * Removes the last row of {@code model}, unless it is the selected row of {@code list}.
     * <p>
     * This is a completion list that loses items while its selected item stays: Swing reports only a change of
     * the visible data.
     */
    private static void shortenList(JList<String> list, DefaultListModel<String> model) {
        int last = model.getSize() - 1;
        if (last > list.getSelectedIndex()) {
            model.remove(last);
        }
    }

    /**
     * Puts the next element of {@code model} into the selected row of {@code list}, removes the row behind it and
     * reports the selected row as the active descendant.
     * <p>
     * This is a completion list that narrows while the user types: another element comes under the selected
     * index, Swing fires no change of the selection because the index is the same, and the application fires the
     * change of the active descendant itself.
     */
    private static void narrowList(JList<String> list, DefaultListModel<String> model) {
        int index = list.getSelectedIndex();
        if (index < 0 || index >= model.getSize() - 1) {
            return;
        }
        model.set(index, model.get(index + 1));
        model.remove(index + 1);
        AccessibleContext context = list.getAccessibleContext();
        Accessible child = context.getAccessibleChild(index);
        context.firePropertyChange(AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY, null, child);
    }

    /**
     * Erases the character before the caret of {@code field} for a press of BackSpace and consumes the event, so
     * that Swing does not get it. Returns whether it handled the event.
     * <p>
     * This is an application that handles the shortcuts of its editor in its event queue: AWT then does not call
     * the AWT listener of the wrapper for the press. The application reports the press with
     * {@code AtkWrapper.reportKeyEvent} before it changes the text. It finds the method by the name of the class,
     * because it is compiled without the jar of the wrapper. A wrapper without the method gets no report, and the
     * field is erased anyway.
     */
    private static boolean handleBackSpaceInEditor(JTextField field, KeyEvent event) {
        if (event.getID() != KeyEvent.KEY_PRESSED || event.getKeyCode() != KeyEvent.VK_BACK_SPACE
                || event.getModifiersEx() != 0) {
            return false;
        }
        try {
            Class.forName(WRAPPER_CLASS).getMethod("reportKeyEvent", KeyEvent.class).invoke(null, event);
        } catch (ReflectiveOperationException e) {
            e.printStackTrace();
        }
        int caret = field.getCaretPosition();
        if (caret > 0) {
            try {
                field.getDocument().remove(caret - 1, 1);
            } catch (BadLocationException e) {
                e.printStackTrace();
            }
        }
        event.consume();
        return true;
    }

    /**
     * Sends {@link #ASSERTIVE_ANNOUNCEMENT} and then {@link #POLITE_ANNOUNCEMENT} for {@code source} with
     * {@code AtkWrapper.announce}, and prints {@link #ANNOUNCE_RESULT_MESSAGE} with the results of the two calls.
     * <p>
     * This is an application that tells the user of a screen reader the result of an action. It finds the
     * method by the name of the class, because it is compiled without the jar of the wrapper.
     */
    private static void announce(AccessibleContext source) {
        try {
            Method announce = Class.forName(WRAPPER_CLASS)
                    .getMethod("announce", AccessibleContext.class, String.class, boolean.class);
            Object assertive = announce.invoke(null, source, ASSERTIVE_ANNOUNCEMENT, true);
            Object polite = announce.invoke(null, source, POLITE_ANNOUNCEMENT, false);
            System.out.println(ANNOUNCE_RESULT_MESSAGE + assertive + " " + polite);
        } catch (ReflectiveOperationException e) {
            // The test waits for the line above, and its message points to this output.
            e.printStackTrace();
        }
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
     * Shows a modal dialog and, when it closes, a second one at once, so that no other window of the application
     * is active between them.
     * <p>
     * This is an application that asks two questions in a row.
     */
    private static void askTwoQuestions(Frame owner) {
        questionDialog(owner, QUESTION_ONE_TITLE, QUESTION_ONE_BUTTON).setVisible(true);
        questionDialog(owner, QUESTION_TWO_TITLE, QUESTION_TWO_BUTTON).setVisible(true);
    }

    /** Builds a modal dialog with one button, which has the focus. The button and the key Escape close it. */
    private static JDialog questionDialog(Frame owner, String title, String buttonText) {
        JDialog dialog = new JDialog(owner, title, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        JButton button = new JButton(buttonText);
        button.addActionListener(event -> dialog.dispose());
        dialog.add(button);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        return dialog;
    }

    /**
     * Builds a modal dialog with one named panel, which has the focus when the dialog opens. The key Escape
     * closes it.
     * <p>
     * This is a dialog that gives the focus to a group of controls before the controls exist, as a toolbar that
     * makes its buttons later.
     */
    private static JDialog groupDialog(Frame owner) {
        JDialog dialog = new JDialog(owner, GROUP_DIALOG_TITLE, true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        JPanel group = new JPanel();
        group.getAccessibleContext().setAccessibleName(GROUP_PANEL_NAME);
        group.setFocusable(true);
        group.setPreferredSize(new Dimension(240, 80));
        dialog.add(group);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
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

    /**
     * Shows the two question dialogs of {@link #askTwoQuestions} without an owner as the only windows, the second
     * one {@link #PAUSE_BETWEEN_DIALOGS_MS} after the first one closed, and exits when the second one closes.
     * <p>
     * This is an application that asks two questions before it opens its first window. Between the two dialogs
     * the application has no window and does some work. In that time the window manager gives the focus to a
     * window of another application, and a screen reader presents that window.
     */
    private static void twoDialogsOnly() throws Exception {
        SwingUtilities.invokeAndWait(
                () -> questionDialog(null, QUESTION_ONE_TITLE, QUESTION_ONE_BUTTON).setVisible(true));
        Thread.sleep(PAUSE_BETWEEN_DIALOGS_MS);
        SwingUtilities.invokeAndWait(
                () -> questionDialog(null, QUESTION_TWO_TITLE, QUESTION_TWO_BUTTON).setVisible(true));
        System.exit(0);
    }
}
