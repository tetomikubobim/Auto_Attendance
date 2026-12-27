package app.autoattend

import android.app.Application
import app.autoattend.automation.trigger.CheckInScheduler
import app.autoattend.core.store.StoreRegistry
import app.autoattend.core.store.StoreRegistryProvider
import app.autoattend.store.galaxy.GalaxyStore
import app.autoattend.store.onestore.OneStore

class AutoAttendApp : Application(), StoreRegistryProvider {
    /** 지원 스토어 목록. 실행 순서도 이 순서 */
    override val storeRegistry = StoreRegistry(
        listOf(
            GalaxyStore,
            OneStore,
        )
    )

    override fun onCreate() {
        super.onCreate()
        CheckInScheduler.sync(this)   // 혹시 알람이 빠져 있으면 다시 걸기
    }
}
