package com.mohnish.island

import android.widget.FrameLayout
import androidx.compose.material3.Text
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * v4.2.48: exact crash deobfuscated —
 * IllegalStateException "ViewTreeLifecycleOwner not found"
 * at AbstractComposeView.onAttachedToWindow ->
 * ensureCompositionCreated -> resolveParentCompositionContext
 * -> createLifecycleAwareWindowRecomposer.
 * Cause: owners were on the inner ComposeView only, while
 * Compose resolves the window recomposer from the wrapper
 * root added to WindowManager (OverlayController +
 * ImportantPopup). Fix: owners on wrapper root too.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class V448OverlayAttachTest {

    private class Owners : LifecycleOwner,
        ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore = ViewModelStore()
        private val controller =
            SavedStateRegistryController.create(this)
        override val savedStateRegistry: SavedStateRegistry
            get() = controller.savedStateRegistry
        fun create() {
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }
    }

    @Test
    fun wrapperRootOwnersAttachWithoutCrash() {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java
        ).setup()
        val activity = controller.get()
        val owners = Owners().also { it.create() }
        val compose = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(owners)
            setViewTreeViewModelStoreOwner(owners)
            setViewTreeSavedStateRegistryOwner(owners)
            setContent { Text("island") }
        }
        // Production hierarchy: wrapper root + ComposeView
        // child, owners on BOTH (the fix).
        val wrapper = FrameLayout(activity).apply {
            setViewTreeLifecycleOwner(owners)
            setViewTreeViewModelStoreOwner(owners)
            setViewTreeSavedStateRegistryOwner(owners)
            addView(compose)
        }
        activity.setContentView(wrapper)
        ShadowLooper.idleMainLooper()
        assertTrue(compose.hasComposition)
        controller.destroy()
    }

    @Test
    fun productionRootsCarryOwners() {
        val overlay = File(
            "src/main/java/com/mohnish/island/" +
                "OverlayController.kt"
        ).readText()
        val popup = File(
            "src/main/java/com/mohnish/island/" +
                "ImportantPopup.kt"
        ).readText()
        // Owners set twice per file: ComposeView + root.
        assertTrue(
            overlay.split("setViewTreeLifecycleOwner(own)")
                .size - 1 >= 2
        )
        assertTrue(
            popup.split("setViewTreeLifecycleOwner(owners)")
                .size - 1 >= 2
        )
    }
}
