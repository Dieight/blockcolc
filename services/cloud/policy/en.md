# Blockcolc Cloud Terms and Privacy Notice

Updated December 13, 2026

## Using the cloud service

Blockcolc works offline. Sign in to sync your records across devices, keep one merged daily backup, and choose whether to use Friends.

Use your own account, keep your password safe, and upload only blueprints and other content you have permission to use and share. Do not access other users’ records, disrupt the service, or abuse friend requests.

One device runs a focus plan. Another signed-in device can take over. Your local records remain available offline. When records diverge, choose what to merge or replace. Replacing cloud data or restoring a backup changes the shared workspace. You can export important records to a local file.

## What the service processes

We store your username, display name, time zone, salted password verifier, and hashed session tokens. Device IDs, names, and last access times support session management and plan takeover. Connection addresses are used to rate-limit requests.

Workspace sync covers tasks, focus history, notes, buildings and rewards, imported blueprints, and some preferences. The cloud keeps the current workspace and one merged recovery snapshot. Imported textures, original audio files, location, and date countdowns stay on your device.

If you import external focus time without reliable start and end times, the service stores a separate credit ledger, total duration and commemorative buildings for your account. Only you can view the totals and buildings in the app. They are not part of the regular workspace, daily recovery snapshot or friend thumbnails. Replacing the workspace hides the old buildings. Contact the maintainers to delete these credits.

When you enable Real weather, Blockcolc sends your location to QWeather for weather and astronomy. Turn it off to use local weather. Update checks request release information from GitHub without sending your Blockcolc account or focus history.

## Optional blueprint submissions

A submission contains the chosen building’s blocks, title, optional credit and permission confirmation. The app strips sign text and normalizes coordinates. Keep private details out of the design, title and credit. The server links your submission to your account for review and withdrawal. Other users cannot browse pending designs.

Submit only original work you can license under Apache-2.0. After review, selected designs, titles and credits may ship in the public repository and app. Withdraw a submission before selection. Pending submissions expire after 90 days. The queue drops withdrawn, rejected and expired designs and keeps their receipts for another 30 days. Selected designs remain available for release and attribution.

## Friends and the focus report

Friends is off by default. Regular friends must accept an invitation. In Friends settings, choose whether to share live status, activity names, start and end times, and daily focus totals. You can also adjust these settings on each friend’s card. Only friends with access to your status can see your focus indicator. The option to show friend houses is on by default. It only controls houses and their window lights for this account on this device. It does not change any sharing permissions.

You choose separately who can see your settlement thumbnail. Existing visit permissions carry over. Friends with permission can see your settlement environment, built-in designs, building positions and progress on your card. Custom designs appear as question marks. The thumbnail excludes task names, notes, blueprint files and session details. Revoking permission stops future access but cannot recall images already saved.

This version removes separate visits, saving friends’ postcards and joint construction. Older clients still support authorized visits, postcards and joint construction by mutual consent. Only focus sessions begun and completed after both friends opt in count toward joint progress. The server shows only their combined progress to the pair. Either friend can reset it by leaving. Changing a friend’s thumbnail permission in this version also ends any joint construction with that friend. Removing a friend or disabling Friends revokes the affected thumbnail and joint construction permissions in both directions.

You can issue a token to an external app and give it permission to report and settle your focus, or to read the data available to you from friends who have opted into external sharing. You can separately opt in to letting friends see your shares in their connected apps. The server keeps a token hash, name, permissions, and expiry. Revoking a token stops its future access.

Sign in to the focus report to view focus data shared by the site owner. The owner can see today’s visitors’ usernames and visit times and the total visits by account. The browser uses a session cookie to keep you signed in.

## Retention and security

The account service uses HTTPS. Passwords use salted scrypt verifiers and sessions use hashed tokens. Server maintainers can access stored cloud data for service operation and recovery. Workspace sync does not provide end-to-end encryption.

Sign out or revoke a device to end its access. The synced workspace and recovery snapshot remain until replaced or deleted on request. Detailed visit times are removed the following day and totals continue to accumulate. Restricted service recovery copies may retain earlier data until they rotate.

## Managing your data

Settings lets you export local JSON, change your password, sign out, revoke devices, or disable sharing. Signing out keeps local and previously synced records. Contact the Blockcolc maintainers to request an account closure, a copy of your data, a correction, or deletion. You can contact the project through its repository. Keep credentials, backups, and detailed records out of public posts.
