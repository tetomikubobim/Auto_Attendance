package app.autoattend.automation

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class CaptureCleanerTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun deletesOnlyDateFoldersOlderThan30Days() {
        val today = LocalDate.of(2027, 1, 31)
        // 30일 전(1/1)까지는 남김. 날짜가 아닌 폴더와 파일은 그대로
        for (d in listOf("2026-12-14", "2026-12-31", "2027-01-01", "2027-01-31", "내폴더")) tmp.newFolder(d).resolve("a.png").writeText("x")
        tmp.newFile("2026-12-01")
        CaptureCleaner.clean(tmp.root, today)
        assertEquals(setOf("2027-01-01", "2027-01-31", "내폴더", "2026-12-01"), tmp.root.list()!!.toSet())
    }

    @Test fun missingFolderIsFine() = CaptureCleaner.clean(tmp.root.resolve("없음"), LocalDate.of(2027, 1, 31))
}
