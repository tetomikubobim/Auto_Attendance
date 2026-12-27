package app.autoattend.store.galaxy

import app.autoattend.core.store.StorePlugin

/** 누를 위치는 assets/scenarios/galaxy.json 에 있음 */
object GalaxyStore : StorePlugin {
    override val id = "galaxy"
    override val displayName = "갤럭시 스토어"
    override val packageName = "com.sec.android.app.samsungapps"
}
