package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure

/** The device must stay signed out regardless of the result of remote revocation.
 * A local storage failure, unlike a transport failure, is not a successful sign-out. */
internal fun signOutCloudDevice(token: String?, detach: () -> Unit, revoke: (String) -> Unit): Boolean {
    detach()
    if (token == null) return true
    return try {
        revoke(token)
        true
    } catch (error: Exception) {
        error is CloudFailure && error.code == "UNAUTHORIZED"
    }
}
