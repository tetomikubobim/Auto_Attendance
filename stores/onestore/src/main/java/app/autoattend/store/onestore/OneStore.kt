package app.autoattend.store.onestore

import app.autoattend.core.store.StorePlugin

/** 누를 위치는 assets/scenarios/onestore.json 에 있음 */
object OneStore : StorePlugin {
    override val id = "onestore"
    override val displayName = "원스토어"
    override val packageName = "com.skt.skaf.A000Z00040"
    /** SKT·자급제, KT, LG U+. 이름만 다르고 화면은 같음 */
    override val packageNames = listOf(packageName, "com.kt.olleh.storefront", "com.lguplus.appstore")
}
