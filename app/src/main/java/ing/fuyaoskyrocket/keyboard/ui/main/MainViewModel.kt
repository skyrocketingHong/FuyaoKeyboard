/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.utils.appContext

class MainViewModel : ViewModel() {

    val toolbarTitle = MutableLiveData(appContext.getString(R.string.app_name))

    fun setToolbarTitle(title: String) {
        toolbarTitle.value = title
    }
}
