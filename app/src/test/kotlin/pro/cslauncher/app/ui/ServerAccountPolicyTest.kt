package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ServerAccountPolicyTest {
    @Test fun serverJoinDoesNotGuessAuthenticationMode() {
        val source = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.exists() }
        val vm = File(source, "pro/cslauncher/app/ui/LauncherViewModel.kt").readText()
        val join = vm.substringAfter("fun playServer(").substringBefore("fun play(")
        val launch = vm.substringAfter("fun play(").substringBefore("private fun authServerFor")
        assertFalse(join.contains("AccountType.MICROSOFT"))
        assertFalse(join.contains("requires a Microsoft account"))
        assertTrue(join.contains("st.activeAccount ?:"))
        assertTrue(join.contains("PendingServer(p.id, address, account.id)"))
        assertTrue(launch.contains("pendingServer?.accountId != st.activeAccount?.id"))
        assertTrue(launch.contains("it.profileId == p.id && it.accountId == account.id"))
        val screen = File(source, "pro/cslauncher/app/ui/screens/ServersScreen.kt").readText()
        assertFalse(screen.contains("Java account required"))
    }
}
