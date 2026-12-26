package org.opentick.android

import org.opentick.android.data.Api
import org.opentick.android.data.ApiException

/** Makes an account on the test server. Its SQLite may be busy with what an earlier test started ("database is locked"). */
fun Api.registerForTest(server: String, user: String) {
    repeat(5) {
        try {
            register(server, user, "$user@example.com", "password12345")
            return
        } catch (e: ApiException) {
            if (e.status != 500) throw e
            Thread.sleep(200)
        }
    }
    register(server, user, "$user@example.com", "password12345")
}
