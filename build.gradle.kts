import com.android.build.gradle.LibraryExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// 모든 모듈 공통 설정은 여기 한 곳에서. 각 모듈 build.gradle.kts 에는 namespace 와 의존성만 둔다.
object Sdk {
    const val COMPILE = 35
    const val MIN = 26      // java.time, 제스처(dispatchGesture)
    const val TARGET = 35
}

subprojects {
    plugins.withId("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = Sdk.COMPILE
            defaultConfig { minSdk = Sdk.MIN }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions { unitTests.isReturnDefaultValues = true }
            // 라이브러리는 targetSdk 가 없어 lint 가 USE_EXACT_ALARM 등을 오판함 → 앱과 같은 값으로 검사
            lint { targetSdk = Sdk.TARGET }
        }
    }
    plugins.withId("com.android.application") {
        extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
            compileSdk = Sdk.COMPILE
            defaultConfig {
                minSdk = Sdk.MIN
                targetSdk = Sdk.TARGET
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        }
    }
    plugins.withId("org.jetbrains.kotlin.android") {
        extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        }
    }
}

// ───────────── Claude 웹에 올릴 묶음 (claude-web-pack/) ─────────────
// 앱을 빌드할 때마다(assembleDebug/assembleRelease) 자동으로 새로 만든다. 직접: ./gradlew webPack
// 내용: 00_START_HERE.md(docs/START_HERE.md), HANDOFF.md, README.md, 시나리오 json 2개, source_all.txt(소스 전부)
val webPack by tasks.registering {
    group = "documentation"
    description = "Claude 웹에 올릴 파일 묶음(claude-web-pack/)을 새로 만든다"
    val root = rootDir
    val out = rootDir.resolve("claude-web-pack")
    outputs.upToDateWhen { false }   // 항상 새로 (빠짐 없이)
    // GitHub 공개본에는 작업 문서가 없음 → 이 묶음은 건너뜀 (안 그러면 빌드가 실패함)
    val docs = listOf("HANDOFF.md", "docs/START_HERE.md").map { root.resolve(it) }
    onlyIf { docs.all { it.exists() } }
    doLast {
        val skipDirs = setOf("build", ".gradle", ".kotlin", "captures", "claude-web-pack", ".idea", "keystore")
        val exts = setOf("kt", "kts", "xml", "json", "properties")
        out.deleteRecursively(); out.mkdirs()
        root.resolve("docs/START_HERE.md").copyTo(out.resolve("00_START_HERE.md"))
        listOf("HANDOFF.md", "README.md").forEach { root.resolve(it).copyTo(out.resolve(it)) }
        listOf("galaxy", "onestore").forEach { s ->
            root.resolve("stores/$s/src/main/assets/scenarios/$s.json").copyTo(out.resolve("$s.json"))
        }
        val files = root.walkTopDown()
            .onEnter { d -> d == root || d.name !in skipDirs }
            .filter { it.isFile && it.extension in exts && it.name != "local.properties" }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .sorted().toList()
        out.resolve("source_all.txt").bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("AutoAttendance 소스 전체. 파일마다 '===== 경로 =====' 머리글.\n파일 목록:\n")
            files.forEach { w.write("  $it\n") }
            files.forEach { w.write("\n\n===== $it =====\n"); w.write(root.resolve(it).readText(Charsets.UTF_8)) }
        }
        logger.lifecycle("claude-web-pack: 소스 ${files.size}개 → $out")
    }
}

project(":app") {
    tasks.matching { it.name == "assembleDebug" || it.name == "assembleRelease" }.configureEach { finalizedBy(webPack) }
}
