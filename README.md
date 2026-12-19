# Gearbox

Keeps a gear or progress tool in sync with your account, so you never type in your stats or gear by hand.

## How to use it

1. Get a sync link (an https address) from the tool you want to use.
2. Paste it into Gearbox's **Sync link** setting.
3. Open your collection log once so it gets read.
4. Press **Sync now** in the Gearbox side panel.

To stop, clear the link.

## What it sends

One snapshot of your own account, only to the link you paste:

- Display name, account type and game mode, and a hash of your account id.
- Skills and XP, quests, achievement diaries, combat achievements and your slayer task.
- The collection log slots you have opened.
- Your worn gear.

## When

- When you press **Sync now** (at most once a minute).
- Automatically at most once an hour while you play, only if something changed. A failed sync is not retried until the next one.
- Never in the Wilderness or on PvP worlds; it waits until you leave.

Your IP address reaches that server with every upload.
