package kirakira.dokidoki.data.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotRulesTest {
    @Test fun preservesSchemeLuaOpenccAndPortableUserDictionaries() {
        for (path in listOf(
            "default.custom.yaml", "scheme/wanxiang.schema.yaml", "dicts/用户词库.dict.yaml",
            "lua/filter/main.lua", "opencc/t2s.json", "opencc/用户词库.txt", "userdb/my.userdb.txt", "words.tsv",
        )) assertTrue(path, SnapshotRules.accepts(path))
    }

    @Test fun excludesLiveStateDeploymentAndRepositoryAutomation() {
        for (path in listOf(
            ".git/config", ".github/workflows/release.yml", "scheme/build/a.yaml", "build/a.table.bin",
            "sync/device/a", "logs/rime.log", "cache/a", ".cache/a", "installation.yaml", "nested/installation.yaml",
            "user.yaml", "luna.userdb/CURRENT", "USER.USERDB/LOG", "luna.userdb.kct", "luna.userdb.rdb",
            "luna.table.bin", "luna.prism.bin", "luna.reverse.bin", "rime.log", "rime.log.1", "a.lock", "a.tmp",
        )) assertFalse(path, SnapshotRules.accepts(path))
    }

    @Test fun neverAcceptsEscapingOrAmbiguousPaths() {
        for (path in listOf("", "/tmp/a", "../a", "scheme/../../a", "a\\b", "C:/a", "a//b", "a/./b", "a/", "a\u0000b")) {
            assertFalse(path, SnapshotRules.accepts(path))
        }
    }
}
