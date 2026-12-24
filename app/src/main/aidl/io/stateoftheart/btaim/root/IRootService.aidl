package io.stateoftheart.btaim.root;

// What the app asks its helper in a root process to do. The helper is started by Sui or Shizuku
// on the app's request and does nothing but this. See RootService.
interface IRootService {
    // Reserved by the Shizuku API: the helper ends its process.
    void destroy() = 16777114;

    // The user and security context the helper runs as, for the log.
    String who() = 1;

    // The system properties whose names start with the prefix, as "name=value" lines.
    String properties(String prefix) = 2;

    // Sets a Bluetooth system property and says whether it reads back as set.
    boolean setProperty(String name, String value) = 3;

    // Removes a Bluetooth system property that did not exist before; false where the phone has no tool for that.
    boolean removeProperty(String name) = 4;

    // Switches Bluetooth on or off, like the switch in system settings.
    boolean bluetooth(boolean on) = 5;
}
