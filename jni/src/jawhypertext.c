/*
 * Java ATK Wrapper for GNOME
 * Copyright (C) 2009 Sun Microsystems Inc.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301 USA
 */

#include "jawcache.h"
#include "jawhyperlink.h"
#include "jawimpl.h"
#include "jawutil.h"
#include <atk/atk.h>
#include <glib.h>

/**
 * (From Atk documentation)
 *
 * AtkHypertext:
 *
 * The ATK interface which provides standard mechanism for manipulating
 * hyperlinks.
 *
 * An interface used for objects which implement linking between
 * multiple resource or content locations, or multiple 'markers'
 * within a single document.  A Hypertext instance is associated with
 * one or more Hyperlinks, which are associated with particular
 * offsets within the Hypertext's included content.  While this
 * interface is derived from Text, there is no requirement that
 * Hypertext instances have textual content; they may implement Image
 * as well, and Hyperlinks need not have non-zero text offsets.
 */

static jclass cachedHypertextAtkHypertextClass = NULL;
static jmethodID cachedHypertextCreateAtkHypertextMethod = NULL;
static jmethodID cachedHypertextGetLinkMethod = NULL;
static jmethodID cachedHypertextGetNLinksMethod = NULL;
static jmethodID cachedHypertextGetLinkIndexMethod = NULL;

static GMutex cache_mutex;
static gboolean cache_initialized = FALSE;

static gboolean jaw_hypertext_init_jni_cache(JNIEnv *jniEnv);

static AtkHyperlink *jaw_hypertext_get_link(AtkHypertext *hypertext,
                                            gint link_index);
static gint jaw_hypertext_get_n_links(AtkHypertext *hypertext);
static gint jaw_hypertext_get_link_index(AtkHypertext *hypertext,
                                         gint char_index);

typedef struct _HypertextData {
    jobject atk_hypertext;
    /*
     * The JawHyperlink of each link index, which this table keeps one reference
     * to. jaw_hypertext_get_link returns its link without a reference of the
     * caller, so the table owns the links it returns.
     */
    GHashTable *links;
} HypertextData;

#define JAW_GET_HYPERTEXT(hypertext, def_ret)                                  \
    JAW_GET_OBJ_IFACE(                                                         \
        hypertext, org_GNOME_Accessibility_AtkInterface_INTERFACE_HYPERTEXT,   \
        HypertextData, atk_hypertext, jniEnv, atk_hypertext, def_ret)

/**
 * AtkHypertextIface:
 * @get_link:
 * @get_n_links:
 * @get_link_index:
 **/
void jaw_hypertext_interface_init(AtkHypertextIface *iface, gpointer data) {
    if (iface == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return;
    }

    iface->get_link = jaw_hypertext_get_link;
    iface->get_n_links = jaw_hypertext_get_n_links;
    iface->get_link_index = jaw_hypertext_get_link_index;
}

/**
 * jaw_hypertext_data_init:
 * @ac: a Java AccessibleContext object
 *
 * Initializes hypertext interface data for an AccessibleContext.
 *
 * Creates a Java AtkHypertext wrapper and stores it in a HypertextData
 * structure.
 *
 * Explicitly manages a JNI local reference frame using
 * PushLocalFrame/PopLocalFrame; all local references are released
 * before the function returns.
 *
 * Returns: (transfer full): HypertextData pointer, or %NULL on error
 */
gpointer jaw_hypertext_data_init(jobject ac) {
    JAW_DEBUG("%p", ac);

    if (ac == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return NULL;
    }

    JNIEnv *jniEnv = jaw_util_get_jni_env();
    if (jniEnv == NULL) {
        g_debug("%s: jniEnv is NULL", G_STRFUNC);
        return NULL;
    }

    if (!jaw_hypertext_init_jni_cache(jniEnv)) {
        g_debug("%s: Failed to initialize JNI cache", G_STRFUNC);
        return NULL;
    }

    if ((*jniEnv)->PushLocalFrame(jniEnv, JAW_DEFAULT_LOCAL_FRAME_SIZE) < 0) {
        g_debug("%s: Failed to create a new local reference frame",
                  G_STRFUNC);
        return NULL;
    }

    jobject jatk_hypertext = (*jniEnv)->CallStaticObjectMethod(
        jniEnv, cachedHypertextAtkHypertextClass,
        cachedHypertextCreateAtkHypertextMethod, ac);
    if ((*jniEnv)->ExceptionCheck(jniEnv) || jatk_hypertext == NULL) {
        jaw_jni_clear_exception(jniEnv);
        g_debug("%s: Failed to create jatk_hypertext using "
                  "create_atk_hypertext method",
                  G_STRFUNC);
        (*jniEnv)->PopLocalFrame(jniEnv, NULL);
        return NULL;
    }

    HypertextData *data = g_new0(HypertextData, 1);
    data->atk_hypertext = (*jniEnv)->NewGlobalRef(jniEnv, jatk_hypertext);
    if (data->atk_hypertext == NULL) {
        g_debug("%s: Failed to create global ref for atk_hypertext",
                  G_STRFUNC);
        g_free(data);
        (*jniEnv)->PopLocalFrame(jniEnv, NULL);
        return NULL;
    }

    data->links = g_hash_table_new_full(g_direct_hash, g_direct_equal, NULL,
                                        g_object_unref);

    (*jniEnv)->PopLocalFrame(jniEnv, NULL);

    return data;
}

/**
 * jaw_hypertext_data_finalize:
 * @p: HypertextData pointer to finalize
 *
 * Cleans up HypertextData when the parent GObject is finalized.
 * Called from jaw_impl_finalize() when the object's reference count reaches
 * zero.
 */
void jaw_hypertext_data_finalize(gpointer p) {
    JAW_DEBUG("%p", p);

    if (p == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return;
    }

    HypertextData *data = (HypertextData *)p;
    if (data == NULL) {
        g_debug("%s: data is null after cast", G_STRFUNC);
        return;
    }

    /* Releases the links; their finalize deletes their global references. */
    g_clear_pointer(&data->links, g_hash_table_destroy);

    JNIEnv *jniEnv = jaw_util_get_jni_env();

    if (jniEnv == NULL) {
        g_debug("%s: JNIEnv is NULL in finalize", G_STRFUNC);
    } else {
        if (data->atk_hypertext != NULL) {
            (*jniEnv)->DeleteGlobalRef(jniEnv, data->atk_hypertext);
            data->atk_hypertext = NULL;
        }
    }

    g_free(data);
}

/**
 * jaw_hypertext_get_link:
 * @hypertext: an #AtkHypertext
 * @link_index: an integer specifying the desired link
 *
 * Gets the link in this hypertext document at index
 * @link_index
 *
 * The links table of the hypertext owns the returned link. It keeps the link
 * of an index while the Java layer returns the same AtkHyperlink for it, which
 * it does for the same Swing link, so repeated calls return one object and
 * create no new one. A new Java link for the index, after a change of the
 * document, replaces the old link and releases it.
 *
 * Invoked from GLib main loop; no Push/PopLocalFrame/DeleteLocalRef needed.
 *
 * Returns: (transfer none): the link in this hypertext document at
 * index @link_index
 **/
static AtkHyperlink *jaw_hypertext_get_link(AtkHypertext *hypertext,
                                            gint link_index) {
    JAW_DEBUG("%p, %d", hypertext, link_index);

    if (hypertext == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return NULL;
    }

    JAW_GET_HYPERTEXT(
        hypertext, NULL); // create local JNI reference `jobject atk_hypertext`

    if (!jaw_hypertext_init_jni_cache(jniEnv)) {
        g_debug("%s: Failed to initialize JNI cache", G_STRFUNC);
        return NULL;
    }

    jobject jhyperlink = (*jniEnv)->CallObjectMethod(
        jniEnv, atk_hypertext, cachedHypertextGetLinkMethod, (jint)link_index);
    if ((*jniEnv)->ExceptionCheck(jniEnv) || jhyperlink == NULL) {
        jaw_jni_clear_exception(jniEnv);
        g_debug("%s: Failed to create jhyperlink using get_link method",
                  G_STRFUNC);
        /* The index has no link now, so the table lets go of the one it had. */
        g_hash_table_remove(data->links, GINT_TO_POINTER(link_index));
        return NULL;
    }

    JawHyperlink *cached =
        g_hash_table_lookup(data->links, GINT_TO_POINTER(link_index));
    if (cached != NULL &&
        (*jniEnv)->IsSameObject(jniEnv, cached->jhyperlink, jhyperlink)) {
        (*jniEnv)->DeleteLocalRef(jniEnv, jhyperlink);
        return ATK_HYPERLINK(cached);
    }

    JawHyperlink *jaw_hyperlink = jaw_hyperlink_new(jhyperlink);
    (*jniEnv)->DeleteLocalRef(jniEnv, jhyperlink);
    if (jaw_hyperlink == NULL) {
        g_debug("%s: Failed to create JawHyperlink object for link_index %d",
                  G_STRFUNC, link_index);
        return NULL;
    }

    /* Replaces the link of the index, if any, and releases it. */
    g_hash_table_insert(data->links, GINT_TO_POINTER(link_index),
                        jaw_hyperlink);

    return ATK_HYPERLINK(jaw_hyperlink);
}

/*
 * A GHRFunc for the links table: TRUE for a link whose index is not below the
 * link count in @count.
 */
static gboolean link_index_is_not_below(gpointer index, gpointer link,
                                        gpointer count) {
    (void)link;
    return GPOINTER_TO_INT(index) >= GPOINTER_TO_INT(count);
}

/**
 * jaw_hypertext_get_n_links:
 * @hypertext: an #AtkHypertext
 *
 * Gets the number of links within this hypertext document.
 *
 * Invoked from GLib main loop; no Push/PopLocalFrame/DeleteLocalRef needed.
 *
 * Returns: the number of links within this hypertext document
 **/
static gint jaw_hypertext_get_n_links(AtkHypertext *hypertext) {
    JAW_DEBUG("%p", hypertext);

    if (hypertext == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return 0;
    }

    JAW_GET_HYPERTEXT(hypertext,
                      0); // create local JNI reference `jobject atk_hypertext`

    if (!jaw_hypertext_init_jni_cache(jniEnv)) {
        g_debug("%s: Failed to initialize JNI cache", G_STRFUNC);
        return 0;
    }

    gint ret = (gint)(*jniEnv)->CallIntMethod(jniEnv, atk_hypertext,
                                              cachedHypertextGetNLinksMethod);
    if ((*jniEnv)->ExceptionCheck(jniEnv)) {
        jaw_jni_clear_exception(jniEnv);
        return 0;
    }

    /*
     * jaw_hypertext_get_link replaces the link of an index only when the index
     * is read again, and nobody reads an index beyond the count. The links of
     * the indexes that the text no longer has are released here, or they would
     * stay until the hypertext goes.
     */
    g_hash_table_foreach_remove(data->links, link_index_is_not_below,
                                GINT_TO_POINTER(ret));

    return ret;
}

/**
 * jaw_hypertext_get_link_index:
 * @hypertext: an #AtkHypertext
 * @char_index: a character index
 *
 * Gets the index into the array of hyperlinks that is associated with
 * the character specified by @char_index.
 *
 * Invoked from GLib main loop; no Push/PopLocalFrame/DeleteLocalRef needed.
 *
 * Returns: an index into the array of hyperlinks in @hypertext,
 * or -1 if there is no hyperlink associated with this character.
 **/
static gint jaw_hypertext_get_link_index(AtkHypertext *hypertext,
                                         gint char_index) {
    JAW_DEBUG("%p, %d", hypertext, char_index);

    if (hypertext == NULL) {
        g_debug("%s: Null argument passed to the function", G_STRFUNC);
        return -1;
    }

    JAW_GET_HYPERTEXT(hypertext,
                      -1); // create local JNI reference `jobject atk_hypertext`

    if (!jaw_hypertext_init_jni_cache(jniEnv)) {
        g_debug("%s: Failed to initialize JNI cache", G_STRFUNC);
        return -1;
    }

    gint ret = (gint)(*jniEnv)->CallIntMethod(jniEnv, atk_hypertext,
                                              cachedHypertextGetLinkIndexMethod,
                                              (jint)char_index);
    if ((*jniEnv)->ExceptionCheck(jniEnv)) {
        jaw_jni_clear_exception(jniEnv);
        return -1;
    }

    return ret;
}

static gboolean jaw_hypertext_init_jni_cache(JNIEnv *jniEnv) {
    JAW_DEBUG("JNIEnv: %p", jniEnv);

    if (jniEnv == NULL) {
        g_debug("%s: jniEnv == NULL", G_STRFUNC);
        return FALSE;
    }

    g_mutex_lock(&cache_mutex);

    if (cache_initialized) {
        g_mutex_unlock(&cache_mutex);
        return TRUE;
    }

    jclass localClass =
        (*jniEnv)->FindClass(jniEnv, "org/GNOME/Accessibility/AtkHypertext");
    if ((*jniEnv)->ExceptionCheck(jniEnv) || localClass == NULL) {
        jaw_jni_clear_exception(jniEnv);
        g_debug("%s: Failed to find AtkHypertext class", G_STRFUNC);
        goto cleanup_and_fail;
    }

    cachedHypertextAtkHypertextClass =
        (*jniEnv)->NewGlobalRef(jniEnv, localClass);
    (*jniEnv)->DeleteLocalRef(jniEnv, localClass);

    if (cachedHypertextAtkHypertextClass == NULL) {
        g_debug(
            "%s: Failed to create global reference for AtkHypertext class",
            G_STRFUNC);
        goto cleanup_and_fail;
    }

    cachedHypertextCreateAtkHypertextMethod = (*jniEnv)->GetStaticMethodID(
        jniEnv, cachedHypertextAtkHypertextClass, "create_atk_hypertext",
        "(Ljavax/accessibility/AccessibleContext;)Lorg/GNOME/Accessibility/"
        "AtkHypertext;");

    cachedHypertextGetLinkMethod = (*jniEnv)->GetMethodID(
        jniEnv, cachedHypertextAtkHypertextClass, "get_link",
        "(I)Lorg/GNOME/Accessibility/AtkHyperlink;");

    cachedHypertextGetNLinksMethod = (*jniEnv)->GetMethodID(
        jniEnv, cachedHypertextAtkHypertextClass, "get_n_links", "()I");

    cachedHypertextGetLinkIndexMethod = (*jniEnv)->GetMethodID(
        jniEnv, cachedHypertextAtkHypertextClass, "get_link_index", "(I)I");

    if ((*jniEnv)->ExceptionCheck(jniEnv) ||
        cachedHypertextCreateAtkHypertextMethod == NULL ||
        cachedHypertextGetLinkMethod == NULL ||
        cachedHypertextGetNLinksMethod == NULL ||
        cachedHypertextGetLinkIndexMethod == NULL) {

        jaw_jni_clear_exception(jniEnv);

        g_debug("%s: Failed to cache one or more AtkHypertext method IDs",
                  G_STRFUNC);
        goto cleanup_and_fail;
    }

    cache_initialized = TRUE;
    g_mutex_unlock(&cache_mutex);

    g_debug("%s: classes and methods cached successfully", G_STRFUNC);

    return TRUE;

cleanup_and_fail:
    if (cachedHypertextAtkHypertextClass != NULL) {
        (*jniEnv)->DeleteGlobalRef(jniEnv, cachedHypertextAtkHypertextClass);
        cachedHypertextAtkHypertextClass = NULL;
    }
    cachedHypertextCreateAtkHypertextMethod = NULL;
    cachedHypertextGetLinkMethod = NULL;
    cachedHypertextGetNLinksMethod = NULL;
    cachedHypertextGetLinkIndexMethod = NULL;

    g_mutex_unlock(&cache_mutex);
    return FALSE;
}

void jaw_hypertext_cache_cleanup(JNIEnv *jniEnv) {
    JAW_DEBUG("JNIEnv: %p", jniEnv);

    if (jniEnv == NULL) {
        g_debug("%s: jniEnv == NULL", G_STRFUNC);
        return;
    }

    g_mutex_lock(&cache_mutex);

    if (cachedHypertextAtkHypertextClass != NULL) {
        (*jniEnv)->DeleteGlobalRef(jniEnv, cachedHypertextAtkHypertextClass);
        cachedHypertextAtkHypertextClass = NULL;
    }
    cachedHypertextCreateAtkHypertextMethod = NULL;
    cachedHypertextGetLinkMethod = NULL;
    cachedHypertextGetNLinksMethod = NULL;
    cachedHypertextGetLinkIndexMethod = NULL;
    cache_initialized = FALSE;

    g_mutex_unlock(&cache_mutex);
}
