# The root helper is started by Sui or Shizuku by its class name, in a process of its own:
# nothing in the app creates it, so it would be taken for unused.
-keep class io.stateoftheart.btaim.root.RootService { *; }
