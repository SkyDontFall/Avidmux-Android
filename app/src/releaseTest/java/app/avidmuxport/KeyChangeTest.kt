// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport

import android.app.Application
import android.content.pm.PackageManager
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * Whether phones that have version 0.3.0 accept the shipping APK as an update, which keeps the app's data. Asks the code of Android's own
 * package manager, as the test phone cannot tell: it installs updates with any key. Only tools/release.py runs this, with
 * -PkeyChange=OLD.apk;NEW.apk. It has checked before that the contents of both APKs belong to their signatures.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], application = Application::class)
class KeyChangeTest {
    private fun android(name: String): Class<*> = PackageManager::class.java.classLoader!!.loadClass(name)

    /** An object of a class whose constructor would need a running package manager. */
    private fun bare(type: Class<*>): Any {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
    }

    /** The key of an APK, with its proof, as Android reads them. */
    private fun keyOf(apk: String): Any {
        val input = ReflectionHelpers.callStaticMethod<Any>(android("android.content.pm.parsing.result.ParseTypeImpl"), "forDefaultParsing")
        val result = ReflectionHelpers.callStaticMethod<Any>(
            android("android.util.apk.ApkSignatureVerifier"), "unsafeGetCertsWithoutVerification",
            ClassParameter(android("android.content.pm.parsing.result.ParseInput"), input), ClassParameter(String::class.java, apk),
            ClassParameter(Int::class.javaPrimitiveType, /* signature type, at least */ 2),
        )
        check(!ReflectionHelpers.callInstanceMethod<Boolean>(result, "isError")) { ReflectionHelpers.callInstanceMethod<String>(result, "getErrorMessage") }
        return ReflectionHelpers.callInstanceMethod(result, "getResult")
    }

    /** What Android decides when an APK with the key [update] is installed over an app with the key [installed]. */
    private fun accepts(installed: Any, update: Any): Boolean {
        val signatures = bare(android("com.android.server.pm.PackageSignatures")).also { ReflectionHelpers.setField(it, "mSigningDetails", installed) }
        val app = bare(android("com.android.server.pm.PackageSetting"))
        ReflectionHelpers.setField(app, "signatures", signatures)
        ReflectionHelpers.setField(app, "mName", "app.avidmuxport")
        val verify = android("com.android.server.pm.PackageManagerServiceUtils").declaredMethods.single { it.name == "verifySignatures" }
        val arguments = verify.parameterTypes.mapIndexed { i, type ->
            when {
                i == 0 -> app
                type.name.endsWith("SigningDetails") -> update
                type == Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        }
        return try {
            verify.apply { isAccessible = true }.invoke(null, *arguments.toTypedArray())
            true
        } catch (e: InvocationTargetException) {
            if (e.targetException.javaClass.simpleName != "PackageManagerException") throw e
            false
        }
    }

    @Test
    fun theOldAppAcceptsTheNewKeyAndNotTheOtherWayRound() {
        val (old, new) = System.getProperty("keyChange")!!.split(";").map(::keyOf)
        assertEquals("the update keeps the data", true, accepts(old, new))
        assertEquals("the old key cannot replace the new one", false, accepts(new, old))
        assertEquals("later updates", true, accepts(new, new))
    }
}
