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

/*
 * The ATK objects that the native layer builds for Swing components: what the
 * AT-SPI bridge reads from them.
 */

#include "jaw-test-jvm.h"

#define STRING_FIXTURE                                                         \
    "(Ljava/lang/String;)Ljavax/accessibility/AccessibleContext;"

/*
 * The smoke test of the harness: a JButton reaches ATK as a push button named
 * by its text. It passes only when the library is bound to the JVM and the
 * upcalls of jaw_object_get_role and jaw_object_get_name reach Java. The Java
 * layer must stay disabled: an enabled one would have loaded the AT-SPI bridge.
 */
static void test_smoke_button(void) {
    jobject context =
        jaw_test_fixture("button", STRING_FIXTURE, jaw_test_string("OK"));
    AtkObject *object = jaw_test_atk_object(context);

    g_assert_nonnull(object);
    g_assert_false(jaw_test_accessibility_enabled());
    g_assert_cmpint(atk_object_get_role(object), ==, ATK_ROLE_PUSH_BUTTON);
    g_assert_cmpstr(atk_object_get_name(object), ==, "OK");
}

/*
 * The same AccessibleContext gives the same ATK object, and another context
 * another object, even for an equal component. jaw_impl_find_instance maps a
 * context through the handle that AtkWrapperDisposer keeps; the stable node
 * contexts of a JTree rely on it (IJPL-242394).
 */
static void test_same_object_for_same_context(void) {
    jobject context =
        jaw_test_fixture("button", STRING_FIXTURE, jaw_test_string("OK"));
    jobject other_context =
        jaw_test_fixture("button", STRING_FIXTURE, jaw_test_string("OK"));

    AtkObject *object = jaw_test_atk_object(context);
    AtkObject *same_object = jaw_test_atk_object(context);
    AtkObject *other_object = jaw_test_atk_object(other_context);

    g_assert_nonnull(object);
    g_assert_true(object == same_object);
    g_assert_nonnull(other_object);
    g_assert_true(object != other_object);
}

/*
 * A labeled combo box is named by its label, not by its selected item
 * (IJPL-262106). A JComboBox always has one accessible child, its popup, and
 * jaw_object_get_name used to return the name of that child's selection.
 */
static void test_combo_box_name_is_its_label(void) {
    jobject context = jaw_test_fixture(
        "labeledComboBox",
        "(Ljava/lang/String;Ljava/lang/String;)Ljavax/accessibility/"
        "AccessibleContext;",
        jaw_test_string("Position"), jaw_test_string("Right"));
    AtkObject *object = jaw_test_atk_object(context);

    g_assert_nonnull(object);
    g_assert_cmpint(atk_object_get_role(object), ==, ATK_ROLE_COMBO_BOX);
    g_assert_cmpstr(atk_object_get_name(object), ==, "Position");
}

/*
 * A collapsed tree node reports ATK_STATE_EXPANDABLE but not
 * ATK_STATE_COLLAPSED (IJPL-237903). Swing reports the Java COLLAPSED state,
 * and jaw_object_ref_state_set drops it: the wrapper reports a collapse as the
 * removal of ATK_STATE_EXPANDED, and no event would remove a COLLAPSED state
 * that a screen reader cached. Before ATK 2.38 the Java state mapped to
 * ATK_STATE_INVALID, so that state must not appear either.
 */
static void test_collapsed_state_is_not_exposed(void) {
    jobject context = jaw_test_fixture(
        "collapsedTreeNode", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    AtkStateSet *states = atk_object_ref_state_set(object);
    g_assert_nonnull(states);

    g_assert_true(atk_state_set_contains_state(states, ATK_STATE_EXPANDABLE));
    g_assert_false(atk_state_set_contains_state(states, ATK_STATE_EXPANDED));
#if ATK_CHECK_VERSION(2, 38, 0)
    g_assert_false(atk_state_set_contains_state(states, ATK_STATE_COLLAPSED));
#endif
    g_assert_false(atk_state_set_contains_state(states, ATK_STATE_INVALID));

    g_object_unref(states);
}

/*
 * An item of a JList is a list item for ATK and has ATK_STATE_FOCUSABLE,
 * although Swing gives it the label role and the states of its renderer, a
 * JLabel. The Java layer removes the focusable state from a label without the
 * focus, so that Orca reads the message of a dialog (IJPL-262205), and it
 * leaves an item alone because the item is not a label here:
 * jaw_util_get_atk_role_from_AccessibleContext turns the label role below a
 * list into ATK_ROLE_LIST_ITEM. If that mapping goes away, an item is a
 * focusable label, which the Java layer exists to prevent.
 */
static void test_list_item_is_focusable_list_item(void) {
    jobject context = jaw_test_fixture(
        "listItem", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    AtkStateSet *states = atk_object_ref_state_set(object);
    g_assert_nonnull(states);

    g_assert_cmpint(atk_object_get_role(object), ==, ATK_ROLE_LIST_ITEM);
    g_assert_true(atk_state_set_contains_state(states, ATK_STATE_FOCUSABLE));

    g_object_unref(states);
}

/*
 * A node of a JTree is a tree item for ATK and has ATK_STATE_FOCUSABLE, for
 * the same reason as an item of a list (IJPL-262205): its role and its states
 * come from the renderer, a JLabel, and the native layer turns the label role
 * below a tree into ATK_ROLE_TREE_ITEM.
 */
static void test_tree_node_is_focusable_tree_item(void) {
    jobject context = jaw_test_fixture(
        "collapsedTreeNode", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    AtkStateSet *states = atk_object_ref_state_set(object);
    g_assert_nonnull(states);

    g_assert_cmpint(atk_object_get_role(object), ==, ATK_ROLE_TREE_ITEM);
    g_assert_true(atk_state_set_contains_state(states, ATK_STATE_FOCUSABLE));

    g_object_unref(states);
}

/*
 * The parent of a menu item is the ATK object of its JMenu, not of the
 * JPopupMenu that holds it (IJPL-242397). The Java unit tests check the upcall
 * get_accessible_parent; this test checks that the native layer finds the ATK
 * object of the menu that the upcall returns.
 */
static void test_menu_item_parent_is_menu(void) {
    jobject contexts = jaw_test_fixture(
        "menuWithItem", "()[Ljavax/accessibility/AccessibleContext;");
    jobject menu_context = jaw_test_array_element(contexts, 0);
    jobject item_context = jaw_test_array_element(contexts, 1);

    AtkObject *item = jaw_test_atk_object(item_context);
    g_assert_nonnull(item);
    AtkObject *parent = atk_object_get_parent(item);
    AtkObject *menu = jaw_test_atk_object(menu_context);

    g_assert_nonnull(parent);
    g_assert_true(parent == menu);
    g_assert_cmpint(atk_object_get_role(parent), ==, ATK_ROLE_MENU);
}

/*
 * "Open " and U+1F4C2, a character outside the Basic Multilingual Plane. In
 * modified UTF-8, which GetStringUTFChars returns and NewStringUTF takes, the
 * character is two encoded surrogates of three bytes each, which is not valid
 * UTF-8.
 */
#define NON_BMP_TEXT "Open \xF0\x9F\x93\x82"

#define CONTEXT_TO_STRING_FIXTURE                                              \
    "(Ljavax/accessibility/AccessibleContext;)Ljava/lang/String;"

/* Asserts that @utf8 is valid UTF-8 and the same text as NON_BMP_TEXT. */
static void assert_non_bmp_text(const gchar *utf8) {
    g_assert_nonnull(utf8);
    g_assert_true(g_utf8_validate(utf8, -1, NULL));
    g_assert_cmpstr(utf8, ==, NON_BMP_TEXT);
}

/* Asserts that the Java string @actual is the same text as NON_BMP_TEXT. */
static void assert_java_non_bmp_text(jobject actual) {
    g_assert_nonnull(actual);
    JNIEnv *env = jaw_test_env();
    jstring expected = jaw_test_string(NON_BMP_TEXT);
    jclass string_class = (*env)->GetObjectClass(env, expected);
    jmethodID equals = (*env)->GetMethodID(env, string_class, "equals",
                                           "(Ljava/lang/Object;)Z");
    g_assert_nonnull(equals);
    /* -Xcheck:jni requires an exception check before the next JNI call. */
    jboolean equal = (*env)->CallBooleanMethod(env, expected, equals, actual);
    g_assert_false((*env)->ExceptionCheck(env));
    g_assert_true(equal);
}

/*
 * The name of an ATK object is valid UTF-8 and the same text as in Java, also
 * with a character outside the Basic Multilingual Plane (IJPL-262655). The
 * AT-SPI bridge sends the name over D-Bus, and libdbus aborts the process on a
 * string that is not valid UTF-8. jaw_object_get_name used to return the
 * modified UTF-8 of GetStringUTFChars, so an application aborted as soon as a
 * client read such a name.
 */
static void test_name_with_non_bmp_character(void) {
    jobject context = jaw_test_fixture("label", STRING_FIXTURE,
                                       jaw_test_string(NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    assert_non_bmp_text(atk_object_get_name(object));
}

/*
 * The description of an ATK object is valid UTF-8 with a character outside the
 * Basic Multilingual Plane (IJPL-262655). jaw_object_get_description had the
 * same conversion as jaw_object_get_name, see
 * test_name_with_non_bmp_character.
 */
static void test_description_with_non_bmp_character(void) {
    jobject context = jaw_test_fixture("buttonWithDescription", STRING_FIXTURE,
                                       jaw_test_string(NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    assert_non_bmp_text(atk_object_get_description(object));
}

/*
 * A name and a description that an AT-SPI client sets through ATK reach Java
 * as the same text, also with a character outside the Basic Multilingual Plane
 * (IJPL-262655). ATK passes UTF-8, and jaw_object_set_name and
 * jaw_object_set_description used to give it to NewStringUTF, which takes
 * modified UTF-8, where a four-byte sequence is not allowed.
 */
static void test_set_name_and_description_with_non_bmp_character(void) {
    jobject context =
        jaw_test_fixture("label", STRING_FIXTURE, jaw_test_string("Old"));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);

    atk_object_set_name(object, NON_BMP_TEXT);
    atk_object_set_description(object, NON_BMP_TEXT);

    assert_java_non_bmp_text(jaw_test_fixture(
        "accessibleName", CONTEXT_TO_STRING_FIXTURE, context));
    assert_java_non_bmp_text(jaw_test_fixture(
        "accessibleDescription", CONTEXT_TO_STRING_FIXTURE, context));
}

/*
 * A name or a description that is not valid UTF-8 changes nothing: Java keeps
 * the name and the description it has (IJPL-262655). Such a string has no Java
 * form, and jaw_object_set_name and jaw_object_set_description must not pass
 * the null of the failed conversion on: a null name removes the name in Java.
 */
static void test_set_name_and_description_that_are_not_utf8(void) {
    jobject context =
        jaw_test_fixture("label", STRING_FIXTURE, jaw_test_string("Old"));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    atk_object_set_name(object, NON_BMP_TEXT);
    atk_object_set_description(object, NON_BMP_TEXT);

    /* 0xFF is not a byte of UTF-8. */
    atk_object_set_name(object, "Open \xFF");
    atk_object_set_description(object, "Open \xFF");

    assert_java_non_bmp_text(jaw_test_fixture(
        "accessibleName", CONTEXT_TO_STRING_FIXTURE, context));
    assert_java_non_bmp_text(jaw_test_fixture(
        "accessibleDescription", CONTEXT_TO_STRING_FIXTURE, context));
}

/*
 * The description and the localized name of an action are valid UTF-8 with a
 * character outside the Basic Multilingual Plane, and a description set through
 * ATK comes back as the same text (IJPL-262655). The AT-SPI bridge sends both
 * strings over D-Bus, like a name; the Java layer gives the localized name the
 * description of the action. jaw_action_set_description used NewStringUTF, see
 * test_set_name_and_description_with_non_bmp_character.
 */
static void test_action_with_non_bmp_character(void) {
    jobject context =
        jaw_test_fixture("buttonWithActionDescription", STRING_FIXTURE,
                         jaw_test_string(NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_ACTION(object));
    AtkAction *action = ATK_ACTION(object);

    assert_non_bmp_text(atk_action_get_description(action, 0));
    assert_non_bmp_text(atk_action_get_localized_name(action, 0));

    jobject other_context = jaw_test_fixture(
        "button", STRING_FIXTURE, jaw_test_string("OK"));
    AtkObject *other_object = jaw_test_atk_object(other_context);
    g_assert_nonnull(other_object);
    g_assert_true(ATK_IS_ACTION(other_object));
    AtkAction *other_action = ATK_ACTION(other_object);

    g_assert_true(atk_action_set_description(other_action, 0, NON_BMP_TEXT));
    assert_non_bmp_text(atk_action_get_description(other_action, 0));
}

/*
 * The description of an image is valid UTF-8 with a character outside the
 * Basic Multilingual Plane (IJPL-262655). The AT-SPI bridge sends it over
 * D-Bus, like a name; jaw_image_get_image_description had the same conversion
 * as jaw_object_get_name.
 */
static void test_image_description_with_non_bmp_character(void) {
    jobject context =
        jaw_test_fixture("labelWithImageDescription", STRING_FIXTURE,
                         jaw_test_string(NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_IMAGE(object));

    assert_non_bmp_text(atk_image_get_image_description(ATK_IMAGE(object)));
}

/*
 * The row and the column descriptions of a table are valid UTF-8 with a
 * character outside the Basic Multilingual Plane (IJPL-262655). The AT-SPI
 * bridge sends them over D-Bus, like a name; jaw_table_get_row_description and
 * jaw_table_get_column_description had the same conversion as
 * jaw_object_get_name. Both write the same buffer, so each one is checked
 * before the other one is read.
 */
static void test_table_descriptions_with_non_bmp_character(void) {
    jobject context = jaw_test_fixture("tableWithDescriptions", STRING_FIXTURE,
                                       jaw_test_string(NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_TABLE(object));
    AtkTable *table = ATK_TABLE(object);

    assert_non_bmp_text(atk_table_get_row_description(table, 0));
    assert_non_bmp_text(atk_table_get_column_description(table, 0));
}

/*
 * The URI of a hyperlink is valid UTF-8 with a character outside the Basic
 * Multilingual Plane (IJPL-262655). The AT-SPI bridge sends it over D-Bus, like
 * a name; jaw_hyperlink_get_uri had the same conversion as jaw_object_get_name.
 */
static void test_hyperlink_uri_with_non_bmp_character(void) {
    jobject context = jaw_test_fixture(
        "htmlLink", STRING_FIXTURE,
        jaw_test_string("https://example.com/" NON_BMP_TEXT));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_HYPERTEXT(object));

    g_assert_cmpint(atk_hypertext_get_n_links(ATK_HYPERTEXT(object)), ==, 1);
    AtkHyperlink *link = atk_hypertext_get_link(ATK_HYPERTEXT(object), 0);
    g_assert_nonnull(link);

    gchar *uri = atk_hyperlink_get_uri(link, 0);
    g_assert_nonnull(uri);
    g_assert_true(g_utf8_validate(uri, -1, NULL));
    g_assert_cmpstr(uri, ==, "https://example.com/" NON_BMP_TEXT);
    g_free(uri);
}

/* Asserts that the Java string @actual is the same text as @expected_utf8. */
static void assert_java_string(jobject actual, const gchar *expected_utf8) {
    g_assert_nonnull(actual);
    JNIEnv *env = jaw_test_env();
    jstring expected = jaw_test_string(expected_utf8);
    jclass string_class = (*env)->GetObjectClass(env, expected);
    jmethodID equals = (*env)->GetMethodID(env, string_class, "equals",
                                           "(Ljava/lang/Object;)Z");
    g_assert_nonnull(equals);
    /* -Xcheck:jni requires an exception check before the next JNI call. */
    jboolean equal = (*env)->CallBooleanMethod(env, expected, equals, actual);
    g_assert_false((*env)->ExceptionCheck(env));
    g_assert_true(equal);
}

/*
 * Text inserted through ATK into an empty field is inserted, and the position
 * after the insertion and the caret are behind it, counted in characters
 * (IJPL-264051). The Java layer read no text from an empty field, because
 * getTextRange(0, 0) of Swing returns null, so it inserted nothing, while
 * jaw_editable_text_insert_text reported the position behind the text.
 */
static void test_insertion_into_empty_field(void) {
    jobject context =
        jaw_test_fixture("textField", STRING_FIXTURE, jaw_test_string(""));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_EDITABLE_TEXT(object));

    gint position = 0;
    atk_editable_text_insert_text(ATK_EDITABLE_TEXT(object), NON_BMP_TEXT, -1,
                                  &position);

    g_assert_cmpint(position, ==, g_utf8_strlen(NON_BMP_TEXT, -1));
    assert_java_string(
        jaw_test_fixture("textOf", CONTEXT_TO_STRING_FIXTURE, context),
        NON_BMP_TEXT);
    g_assert_cmpint(atk_text_get_caret_offset(ATK_TEXT(object)), ==, position);
}

/*
 * Text inserted through ATK at a position past the end of a field is appended,
 * and the position after the insertion is the new end of the text, not the
 * given position plus the length of the text (IJPL-264051). The Java layer
 * clamps the position to the text, and jaw_editable_text_insert_text counted
 * from the unclamped one, so the position and the caret pointed past the end.
 */
static void test_insertion_past_the_end(void) {
    jobject context =
        jaw_test_fixture("textField", STRING_FIXTURE, jaw_test_string("AB"));
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_EDITABLE_TEXT(object));

    gint position = 10;
    atk_editable_text_insert_text(ATK_EDITABLE_TEXT(object), "C", -1,
                                  &position);

    g_assert_cmpint(position, ==, 3);
    assert_java_string(
        jaw_test_fixture("textOf", CONTEXT_TO_STRING_FIXTURE, context), "ABC");
}

/*
 * Two calls of atk_hypertext_get_link for the same link return the same
 * AtkHyperlink, and another link has another one (IJPL-264051). The function
 * returns its link without a reference of the caller, so the native layer owns
 * it; it used to create a new object with a JNI global reference on every call
 * and never released it, so every read of a link over AT-SPI leaked one.
 */
static void test_same_link_gives_the_same_object(void) {
    jobject context = jaw_test_fixture(
        "htmlPaneWithLinks", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_HYPERTEXT(object));
    AtkHypertext *hypertext = ATK_HYPERTEXT(object);

    AtkHyperlink *first = atk_hypertext_get_link(hypertext, 0);
    g_assert_nonnull(first);
    g_assert_true(atk_hypertext_get_link(hypertext, 0) == first);

    AtkHyperlink *second = atk_hypertext_get_link(hypertext, 1);
    g_assert_nonnull(second);
    g_assert_true(second != first);
}

/*
 * After a change of the document, the link of an index is a new AtkHyperlink,
 * and the native layer releases the old one (IJPL-264051). Swing builds new
 * links for a changed document; the native layer keeps one link per index and
 * replaces it when the Java layer returns another link, so the links of a
 * hypertext that changes often do not pile up.
 */
static void test_replaced_link_is_released(void) {
    jobject context = jaw_test_fixture(
        "htmlPaneWithLinks", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_HYPERTEXT(object));
    AtkHypertext *hypertext = ATK_HYPERTEXT(object);

    AtkHyperlink *old_link = atk_hypertext_get_link(hypertext, 0);
    g_assert_nonnull(old_link);
    gpointer old_link_alive = old_link;
    g_object_add_weak_pointer(G_OBJECT(old_link), &old_link_alive);

    g_assert_nonnull(jaw_test_fixture(
        "setHtmlPaneText",
        "(Ljavax/accessibility/AccessibleContext;)Ljavax/accessibility/"
        "AccessibleContext;",
        context));
    AtkHyperlink *new_link = atk_hypertext_get_link(hypertext, 0);

    g_assert_nonnull(new_link);
    g_assert_null(old_link_alive);
}

/*
 * The link of an index that the text no longer has is released when the links
 * are counted again, and that index gives no link (IJPL-264051). The native
 * layer replaces the link of an index only when the index is read again, and
 * nobody reads an index beyond the count, so the links of a text that lost
 * some of them would stay until the hypertext goes.
 */
static void test_link_of_a_removed_index_is_released(void) {
    jobject context = jaw_test_fixture(
        "htmlPaneWithLinks", "()Ljavax/accessibility/AccessibleContext;");
    AtkObject *object = jaw_test_atk_object(context);
    g_assert_nonnull(object);
    g_assert_true(ATK_IS_HYPERTEXT(object));
    AtkHypertext *hypertext = ATK_HYPERTEXT(object);

    g_assert_cmpint(atk_hypertext_get_n_links(hypertext), ==, 2);
    AtkHyperlink *second_link = atk_hypertext_get_link(hypertext, 1);
    g_assert_nonnull(second_link);
    gpointer second_link_alive = second_link;
    g_object_add_weak_pointer(G_OBJECT(second_link), &second_link_alive);

    g_assert_nonnull(jaw_test_fixture(
        "setHtmlPaneText",
        "(Ljavax/accessibility/AccessibleContext;)Ljavax/accessibility/"
        "AccessibleContext;",
        context));

    g_assert_cmpint(atk_hypertext_get_n_links(hypertext), ==, 1);
    g_assert_null(second_link_alive);
    g_assert_null(atk_hypertext_get_link(hypertext, 1));
}

int main(int argc, char **argv) {
    jaw_test_init(&argc, &argv);

    jaw_test_add("/jaw/smoke/button", test_smoke_button);
    jaw_test_add("/jaw/impl/same-object-for-same-context",
                 test_same_object_for_same_context);
    jaw_test_add("/jaw/object/combo-box-name-is-its-label",
                 test_combo_box_name_is_its_label);
    jaw_test_add("/jaw/object/collapsed-state-is-not-exposed",
                 test_collapsed_state_is_not_exposed);
    jaw_test_add("/jaw/object/list-item-is-focusable-list-item",
                 test_list_item_is_focusable_list_item);
    jaw_test_add("/jaw/object/tree-node-is-focusable-tree-item",
                 test_tree_node_is_focusable_tree_item);
    jaw_test_add("/jaw/object/menu-item-parent-is-menu",
                 test_menu_item_parent_is_menu);
    jaw_test_add("/jaw/object/name-with-non-bmp-character",
                 test_name_with_non_bmp_character);
    jaw_test_add("/jaw/object/description-with-non-bmp-character",
                 test_description_with_non_bmp_character);
    jaw_test_add("/jaw/object/set-name-and-description-with-non-bmp-character",
                 test_set_name_and_description_with_non_bmp_character);
    jaw_test_add("/jaw/object/set-name-and-description-that-are-not-utf8",
                 test_set_name_and_description_that_are_not_utf8);
    jaw_test_add("/jaw/action/action-with-non-bmp-character",
                 test_action_with_non_bmp_character);
    jaw_test_add("/jaw/image/image-description-with-non-bmp-character",
                 test_image_description_with_non_bmp_character);
    jaw_test_add("/jaw/table/table-descriptions-with-non-bmp-character",
                 test_table_descriptions_with_non_bmp_character);
    jaw_test_add("/jaw/hyperlink/uri-with-non-bmp-character",
                 test_hyperlink_uri_with_non_bmp_character);
    jaw_test_add("/jaw/editable-text/insertion-into-empty-field",
                 test_insertion_into_empty_field);
    jaw_test_add("/jaw/editable-text/insertion-past-the-end",
                 test_insertion_past_the_end);
    jaw_test_add("/jaw/hypertext/same-link-gives-the-same-object",
                 test_same_link_gives_the_same_object);
    jaw_test_add("/jaw/hypertext/replaced-link-is-released",
                 test_replaced_link_is_released);
    jaw_test_add("/jaw/hypertext/link-of-a-removed-index-is-released",
                 test_link_of_a_removed_index_is_released);

    return jaw_test_run();
}
