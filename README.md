# Mocap Plus - ParCool

Makes [ParCool!](https://modrinth.com/mod/parcool) moves show up in mocap recordings, like wall runs, vaults, dives, rolls, ziplines and hanging on edges.

**How to use it**
1. Install [Mocap Plus](https://modrinth.com/mod/mocap-plus), ParCool and this addon
2. Record with `/mocap record <name>` and stop with `/mocap stop`
3. Play it with `/mocap play <name>`

Only the server needs this addon. Recordings from before you installed it need to be redone.

Needs ParCool 4.0.2 or newer.

## Building

Put the Mocap Plus and ParCool jars in `libs/neoforge` and run `gradlew build`. `gradlew runClient -PclientTest` tests it in the game. Each Minecraft version is on its own branch.
