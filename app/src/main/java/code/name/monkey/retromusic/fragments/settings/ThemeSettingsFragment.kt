/*
 * Copyright (c) 2020 Hemanth Savarla.
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 */
package code.name.monkey.retromusic.fragments.settings

import com.bumptech.glide.request.transition.Transition
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.Glide
import code.name.monkey.retromusic.activities.MainActivity
import androidx.core.graphics.drawable.IconCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import android.widget.Toast
import android.widget.EditText
import android.net.Uri
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.Intent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import code.name.monkey.retromusic.util.AppIconManager
import androidx.core.content.ContextCompat
import android.widget.CheckedTextView
import android.widget.ArrayAdapter
import android.view.ViewGroup
import android.view.View
import android.annotation.SuppressLint
import android.os.Bundle
import androidx.core.content.edit
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import code.name.monkey.appthemehelper.ACCENT_COLORS
import code.name.monkey.appthemehelper.ACCENT_COLORS_SUB
import code.name.monkey.appthemehelper.ThemeStore
import code.name.monkey.appthemehelper.common.prefs.supportv7.ATEColorPreference
import code.name.monkey.appthemehelper.common.prefs.supportv7.ATESwitchPreference
import code.name.monkey.appthemehelper.util.ColorUtil
import code.name.monkey.appthemehelper.util.VersionUtils
import code.name.monkey.retromusic.*
import code.name.monkey.retromusic.appshortcuts.DynamicShortcutManager
import code.name.monkey.retromusic.extensions.materialDialog
import code.name.monkey.retromusic.fragments.NowPlayingScreen.*
import code.name.monkey.retromusic.util.PreferenceUtil
import com.afollestad.materialdialogs.color.colorChooser
import com.google.android.material.color.DynamicColors

/**
 * @author Hemanth S (h4h13).
 */

class ThemeSettingsFragment : AbsSettingsFragment() {
    private val shortcutPicture =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) askShortcutName(uri)
        }

    private fun askShortcutName(picture: Uri) {
        val input = EditText(requireContext()).apply { setText(R.string.app_name) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.shortcut_name)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                pinShortcut(picture, input.text.toString().trim())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pinShortcut(picture: Uri, name: String) {
        val appContext = requireContext().applicationContext
        Glide.with(appContext).asBitmap().load(picture).centerCrop()
            .into(object : CustomTarget<Bitmap>(288, 288) {
                override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                    // An adaptive icon only shows the middle two thirds of its canvas
                    val canvasBitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
                    Canvas(canvasBitmap).drawBitmap(resource, null, Rect(72, 72, 360, 360), null)
                    val label = name.ifEmpty { appContext.getString(R.string.app_name) }
                    val shortcut = ShortcutInfoCompat.Builder(
                        appContext, "photo_" + System.currentTimeMillis()
                    )
                        .setShortLabel(label)
                        .setIcon(IconCompat.createWithAdaptiveBitmap(canvasBitmap))
                        .setIntent(
                            Intent(appContext, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                        )
                        .build()
                    if (!ShortcutManagerCompat.requestPinShortcut(appContext, shortcut, null)) {
                        Toast.makeText(appContext, R.string.shortcut_failed, Toast.LENGTH_LONG).show()
                    }
                }

                override fun onLoadCleared(placeholder: Drawable?) = Unit
            })
    }

    private fun showAppIconDialog() {
        val context = requireContext()
        val icons = AppIconManager.AppIcon.values()
        val padding = (16 * resources.displayMetrics.density).toInt()
        val iconSize = (48 * resources.displayMetrics.density).toInt()
        val adapter = object : ArrayAdapter<AppIconManager.AppIcon>(
            context, android.R.layout.simple_list_item_single_choice, icons
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as CheckedTextView
                val icon = icons[position]
                view.setText(icon.title)
                val drawable = ContextCompat.getDrawable(context, icon.icon)
                drawable?.setBounds(0, 0, iconSize, iconSize)
                view.setCompoundDrawablesRelative(drawable, null, null, null)
                view.compoundDrawablePadding = padding
                view.setPadding(padding, padding / 2, padding, padding / 2)
                return view
            }
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.app_icon)
            .setSingleChoiceItems(adapter, AppIconManager.current(context).ordinal) { dialog, which ->
                AppIconManager.select(context, icons[which])
                if (VersionUtils.hasNougatMR()) {
                    DynamicShortcutManager(context).updateDynamicShortcuts()
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.shortcut_from_photo) { _, _ ->
                shortcutPicture.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
            .show()
    }

    @SuppressLint("CheckResult")
    override fun invalidateSettings() {
        val generalTheme: Preference? = findPreference(GENERAL_THEME)
        generalTheme?.let {
            setSummary(it)
            it.setOnPreferenceChangeListener { _, newValue ->
                setSummary(it, newValue)
                ThemeStore.markChanged(requireContext())

                if (VersionUtils.hasNougatMR()) {
                    DynamicShortcutManager(requireContext()).updateDynamicShortcuts()
                }
                restartActivity()
                true
            }
        }

        listOf("pref_player_canvas_mode", "pref_tiktok_swipe_axis").forEach { key ->
            findPreference<Preference>(key)?.let { preference ->
                setSummary(preference)
                preference.setOnPreferenceChangeListener { changed, value ->
                    setSummary(changed, value)
                    true
                }
            }
        }

        findPreference<Preference>("app_icon")?.setOnPreferenceClickListener {
            showAppIconDialog()
            true
        }

        val accentColorPref: ATEColorPreference? = findPreference(ACCENT_COLOR)
        val accentColor = ThemeStore.accentColor(requireContext())
        accentColorPref?.setColor(accentColor, ColorUtil.darkenColor(accentColor))
        accentColorPref?.setOnPreferenceClickListener {
            materialDialog().show {
                colorChooser(
                    initialSelection = accentColor,
                    showAlphaSelector = false,
                    colors = ACCENT_COLORS,
                    subColors = ACCENT_COLORS_SUB, allowCustomArgb = true
                ) { _, color ->
                    ThemeStore.editTheme(requireContext()).accentColor(color).commit()
                    if (VersionUtils.hasNougatMR())
                        DynamicShortcutManager(requireContext()).updateDynamicShortcuts()
                    restartActivity()
                }
            }
            return@setOnPreferenceClickListener true
        }
        val blackTheme: ATESwitchPreference? = findPreference(BLACK_THEME)
        blackTheme?.setOnPreferenceChangeListener { _, _ ->
            ThemeStore.markChanged(requireContext())
            if (VersionUtils.hasNougatMR()) {
                requireActivity().setTheme(PreferenceUtil.themeResFromPrefValue("black"))
                DynamicShortcutManager(requireContext()).updateDynamicShortcuts()
            }
            restartActivity()
            true
        }

        val desaturatedColor: ATESwitchPreference? = findPreference(DESATURATED_COLOR)
        desaturatedColor?.setOnPreferenceChangeListener { _, value ->
            val desaturated = value as Boolean
            ThemeStore.prefs(requireContext()).edit {
                putBoolean("desaturated_color", desaturated)
            }
            PreferenceUtil.isDesaturatedColor = desaturated
            restartActivity()
            true
        }

        val colorAppShortcuts: TwoStatePreference? = findPreference(SHOULD_COLOR_APP_SHORTCUTS)
        if (!VersionUtils.hasNougatMR()) {
            colorAppShortcuts?.isVisible = false
        } else {
            colorAppShortcuts?.isChecked = PreferenceUtil.isColoredAppShortcuts
            colorAppShortcuts?.setOnPreferenceChangeListener { _, newValue ->
                PreferenceUtil.isColoredAppShortcuts = newValue as Boolean
                DynamicShortcutManager(requireContext()).updateDynamicShortcuts()
                true
            }
        }

        val materialYou: ATESwitchPreference? = findPreference(MATERIAL_YOU)
        materialYou?.setOnPreferenceChangeListener { _, newValue ->
            if (newValue as Boolean) {
                DynamicColors.applyToActivitiesIfAvailable(App.getContext())
            }
            restartActivity()
            true
        }
        val wallpaperAccent: ATESwitchPreference? = findPreference(WALLPAPER_ACCENT)
        wallpaperAccent?.setOnPreferenceChangeListener { _, _ ->
            restartActivity()
            true
        }
        val customFont: ATESwitchPreference? = findPreference(CUSTOM_FONT)
        customFont?.setOnPreferenceChangeListener { _, _ ->
            restartActivity()
            true
        }

        val adaptiveColor: ATESwitchPreference? = findPreference(ADAPTIVE_COLOR_APP)
        adaptiveColor?.isEnabled =
            PreferenceUtil.nowPlayingScreen in listOf(Normal, Material, Flat)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_general)
        val wallpaperAccent: ATESwitchPreference? = findPreference(WALLPAPER_ACCENT)
        wallpaperAccent?.isVisible = VersionUtils.hasOreoMR1() && !VersionUtils.hasS()
    }
}
