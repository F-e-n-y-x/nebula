Fixes from [moonlight-common-c](https://github.com/moonlight-stream/moonlight-common-c) that the pinned
version of our fork does not have yet: checks on data from the network, crashes, and recovery after packet
loss. Each file names its author and original commit (GPL-3.0, like the library).

The Gradle task `:engine:patchCommonC` applies them in order before the native build. When the submodule moves
to a version that includes a fix, delete its file here.
