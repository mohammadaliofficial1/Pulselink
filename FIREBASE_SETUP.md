# RemotePulse Firebase Realtime Database & WebRTC Setup Guide

## 1. Enable Firebase Realtime Database
1. Open the [Firebase Console](https://console.firebase.google.com/) and select project **`gen-lang-client-0236707884`**.
2. Go to **Build -> Realtime Database -> Create Database**.
3. Choose your preferred region (for example `us-central1` -> `https://gen-lang-client-0236707884-default-rtdb.firebaseio.com`).
4. Paste the contents of `database.rules.json` into the **Rules** tab (or deploy via `firebase deploy --only database`).
5. In the RemotePulse Android app under **Setup -> Realtime DB Endpoint**, verify or enter your database URL.

## 2. Realtime Database Structure (`devices/{deviceId}/`)
```json
{
  "devices": {
    "<deviceId>": {
      "meta": {
        "ownerUid": "<firebase_auth_uid>",
        "controllerUid": "<paired_controller_uid_or_null>",
        "deviceName": "Pixel 8 Pro",
        "pairingCode": "492-817",
        "pairingStatus": "awaiting_pair"
      },
      "status": {
        "online": true,
        "batteryLevel": 84,
        "isCharging": false,
        "networkType": "wifi",
        "location": {
          "latitude": 23.8103,
          "longitude": 90.4125,
          "accuracy": 12.4,
          "timestamp": 1765480000000
        },
        "activeApp": "com.aistudio.remotepulse.vktmrx",
        "lastUpdated": 1765480000000
      },
      "commands": {
        "<commandId>": {
          "type": "list_files",
          "payload": { "directory": "pictures" },
          "issuedBy": "<controller_uid>",
          "createdAt": 1765480001000
        }
      },
      "responses": {
        "<commandId>": {
          "commandId": "<commandId>",
          "type": "list_files",
          "status": "success",
          "data": { "files": [] },
          "respondedAt": 1765480002000
        }
      },
      "webrtc": {
        "offer": { "sdp": "...", "type": "offer" },
        "answer": { "sdp": "...", "type": "answer" },
        "iceCandidates": {
          "controller": {},
          "device": {}
        }
      }
    }
  }
}
```

## 3. Zero-Server-Storage P2P Transfer Protocol
- Media files, documents, and captured camera frames are **never** uploaded to Firebase Storage or any external server.
- Files are read in 16 KB chunks directly on the Android device and streamed over WebRTC `DataChannel` (`remote-pulse-control` / `remote-pulse-transfer`) with `fileMeta`, `chunkIndex`, `totalChunks`, `progress`, and `eof` framing.
