// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller

import android.app.Application
import org.conscrypt.Conscrypt
import java.security.Security

class JioInstallerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Security.getProvider("Conscrypt") == null) {
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        }
    }
}
