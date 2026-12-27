package app.autoattend.core.scenario

import android.content.Context
import app.autoattend.core.model.Scenario
import app.autoattend.core.store.StorePlugin
import java.io.File

/**
 * 시나리오 불러오기. 우선순위:
 *  1) 덮어쓰기 파일  Android/data/<앱>/files/scenarios/<storeId>.json   ← 재빌드 없이 휴대폰에서 바로 수정
 *  2) 앱에 내장된 assets/scenarios/<storeId>.json
 */
object ScenarioSource {

    fun overrideFile(context: Context, store: StorePlugin): File? =
        context.getExternalFilesDir("scenarios")?.let { File(it, "${store.id}.json") }

    fun isOverridden(context: Context, store: StorePlugin): Boolean =
        overrideFile(context, store)?.isFile == true

    fun load(context: Context, store: StorePlugin): Scenario {
        val file = overrideFile(context, store)
        val json = if (file?.isFile == true) file.readText()
        else context.assets.open(store.scenarioAsset).bufferedReader().use { it.readText() }
        val scenario = ScenarioParser.parse(json)
        require(scenario.storeId == store.id) {
            "시나리오 storeId(${scenario.storeId})가 스토어 id(${store.id})와 다름"
        }
        return scenario
    }
}
