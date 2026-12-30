// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.ParcelFileDescriptor
import app.reelseam.addon.AddOn
import app.reelseam.addon.AddOnJob
import app.reelseam.addon.AddOnService
import app.reelseam.addon.IAddOn
import app.reelseam.addon.IAddOnListener
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONObject
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager

/** Knows an app with another signing key. Robolectric's has the same for all. */
@Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
class HostPackageManager : ShadowApplicationPackageManager() {
    @Implementation
    override fun checkSignatures(uid1: Int, uid2: Int): Int =
        if (HostAddOn.STRANGER in listOf(uid1, uid2) && uid1 != uid2) PackageManager.SIGNATURE_NO_MATCH else PackageManager.SIGNATURE_MATCH
}

/** The real service of an add-on, with other work to do. */
class TestAddOnService : AddOnService() {
    override fun run(request: JSONObject, input: InputStream, output: OutputStream, job: AddOnJob) = HostAddOn.work(request, input, output, job)
}

/** An add-on that is installed on Robolectric's phone. */
object HostAddOn {
    const val STRANGER = 10_999
    private const val PACKAGE = "app.reelseam.captions"
    private val name = ComponentName(PACKAGE, "$PACKAGE.Service")
    private val app get() = RuntimeEnvironment.getApplication()

    @Volatile var work: (JSONObject, InputStream, OutputStream, AddOnJob) -> JSONObject = { _, _, _, _ -> JSONObject() }
    /** The ends of the pipes that the add-on's process has. */
    private val held = mutableListOf<ParcelFileDescriptor>()

    /** What a phone does between two processes: the add-on gets copies of the ends. */
    private fun remote(service: IAddOn) = object : IAddOn.Stub() {
        override fun start(request: String, input: ParcelFileDescriptor, output: ParcelFileDescriptor, listener: IAddOnListener) {
            val copies = listOf(input.dup(), output.dup())
            synchronized(held) { held += copies }
            service.start(request, copies[0], copies[1], listener)
        }

        override fun cancel(listener: IAddOnListener) = service.cancel(listener)
    }

    fun install(
        oldest: Int = AddOn.OLDEST_PROTOCOL, newest: Int = AddOn.PROTOCOL, uid: Int = 10_500, permission: String = AddOn.permission(app.packageName),
        answers: Boolean = true, does: (JSONObject, InputStream, OutputStream, AddOnJob) -> JSONObject = { _, _, _, _ -> JSONObject() },
    ) {
        work = does
        val packages = shadowOf(app.packageManager)
        val info = ApplicationInfo().also { it.packageName = PACKAGE; it.uid = uid }
        packages.installPackage(PackageInfo().also { it.packageName = PACKAGE; it.applicationInfo = info })
        packages.addOrUpdateService(ServiceInfo().also {
            it.packageName = PACKAGE
            it.name = name.className
            it.applicationInfo = info
            it.permission = permission
            it.exported = true
            it.metaData = Bundle().apply {
                putInt(AddOn.META_OLDEST, oldest)
                putInt(AddOn.META_NEWEST, newest)
                putString(AddOn.META_CAPABILITY, AddOn.CAPTIONS)
                putString(AddOn.META_LANGUAGES, "de,en,ja")
            }
        })
        packages.addIntentFilterForService(name, IntentFilter(AddOn.ACTION))
        val service = Robolectric.buildService(TestAddOnService::class.java).create().get()
        if (answers) shadowOf(app).setComponentNameAndServiceForBindService(name, remote(IAddOn.Stub.asInterface(service.onBind(null))))
        else shadowOf(app).declareComponentUnbindable(name)
    }

    /** What the rest of the phone sees when Android ends the add-on's process. */
    fun dies() {
        synchronized(held) { held.forEach { it.close() }; held.clear() }
        shadowOf(app).boundServiceConnections.forEach { it.onServiceDisconnected(name) }
    }
}
