package com.reel.core.source.spider

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dalvik.system.DexClassLoader

/**
 * Silently hides intrusive UI banners (e.g. neon-blue "正在初始化本地代理" / "Go 多线程..." bars)
 * that third-party Type-3 spider JARs inject directly into the host Activity's DecorView or
 * android.R.id.content via ActivityThread reflection.
 *
 * Hides the injected view (GONE + alpha 0f) rather than removing it, so the spider's own
 * lifecycle callbacks/runnables never throw NPE or interrupt background proxy initialization.
 */
object SpiderOverlaySilencer {

    private val SPIDER_BANNER_KEYWORDS = listOf(
        "本地代理",
        "初始化本地",
        "多线程",
        "proxy",
        "wex",
        "go 多线程",
        "spider"
    )

    fun attach(activity: Activity) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val content = decor.findViewById<ViewGroup>(android.R.id.content)

        // Snapshot existing legitimate children right after setContent { ... }
        val knownDecorChildren = HashSet<View>().apply {
            for (i in 0 until decor.childCount) add(decor.getChildAt(i))
        }
        val knownContentChildren = HashSet<View>().apply {
            if (content != null) {
                for (i in 0 until content.childCount) add(content.getChildAt(i))
            }
        }

        // Sweep any already-injected spider views in case spider initialized before attach()
        decor.post {
            sweepGroup(decor, knownDecorChildren, strictContentContainer = false)
            if (content != null) {
                sweepGroup(content, knownContentChildren, strictContentContainer = true)
            }
        }

        decor.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                if (child == null || child in knownDecorChildren) return
                inspectAndSilence(child, strictContentContainer = false)
            }

            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })

        content?.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                if (child == null || child in knownContentChildren) return
                inspectAndSilence(child, strictContentContainer = true)
            }

            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })
    }

    private fun sweepGroup(group: ViewGroup, known: Set<View>, strictContentContainer: Boolean) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child !in known) {
                inspectAndSilence(child, strictContentContainer)
            }
        }
    }

    private fun inspectAndSilence(view: View, strictContentContainer: Boolean) {
        if (isLegitimateHostView(view)) return
        if (strictContentContainer || isSpiderInjectedView(view)) {
            lockHidden(view)
            return
        }
        // Spider JARs sometimes add an empty container first and populate its TextView on the next frame
        view.post {
            if (!isLegitimateHostView(view) && isSpiderInjectedView(view)) {
                lockHidden(view)
            }
        }
    }

    private fun isLegitimateHostView(view: View): Boolean {
        val id = view.id
        if (id == android.R.id.statusBarBackground ||
            id == android.R.id.navigationBarBackground ||
            id == android.R.id.content
        ) {
            return true
        }
        val name = view.javaClass.name
        return name.startsWith("androidx.compose.") ||
            name.startsWith("com.android.internal.")
    }

    private fun isSpiderInjectedView(root: View): Boolean {
        if (root.javaClass.classLoader is DexClassLoader) return true
        if (root is TextView) {
            val text = root.text?.toString()?.lowercase().orEmpty()
            if (SPIDER_BANNER_KEYWORDS.any { text.contains(it) }) return true
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (isSpiderInjectedView(root.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun lockHidden(view: View) {
        view.visibility = View.GONE
        view.alpha = 0f
        view.scaleY = 0f
        view.translationY = -10_000f
        // Keep it hidden even if the spider tries to flip visibility back to VISIBLE on progress updates
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.visibility != View.GONE || v.alpha != 0f) {
                v.visibility = View.GONE
                v.alpha = 0f
                v.scaleY = 0f
                v.translationY = -10_000f
            }
        }
    }
}
