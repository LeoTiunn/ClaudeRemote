package com.termux.terminal;

/**
 * A TerminalSession whose process runs on another machine instead of in a local pty.
 *
 * Data flow:
 *   remote bytes → receive() → mProcessToTerminalIOQueue → emulator (main thread)
 *   user input → mTerminalToProcessIOQueue → writer thread → Remote.send()
 */
public class RemoteTerminalSession extends TerminalSession {

  private static final int MSG_NEW_INPUT = 1;
  private static final int CHUNK = 8192;

  /** The far end. */
  public interface Remote {
    void send(byte[] bytes, int count);
    void resize(int columns, int rows);
    void close();
  }

  private volatile Remote mRemote;
  private volatile boolean mRunning = false;

  public RemoteTerminalSession(TerminalSessionClient client) {
    super("/bin/sh", "/", new String[]{"/bin/sh"}, new String[0], null, client);
  }

  /** Create the emulator without any I/O. Main thread only, before connecting. */
  public void initializeEmulator(int columns, int rows) {
    mEmulator = new TerminalEmulator(this, columns, rows, 0, 0, null, mClient);
    mShellPid = 1;
    mRunning = true;
    mClient.setTerminalShellPid(this, mShellPid);
  }

  /** Start sending what the user types. */
  public void start(Remote remote) {
    mRemote = remote;
    new Thread("RemoteTerminalWriter") {
      @Override
      public void run() {
        byte[] buffer = new byte[4096];
        while (mRunning) {
          int n = mTerminalToProcessIOQueue.read(buffer, true);
          if (n == -1) break;
          remote.send(buffer, n);
        }
      }
    }.start();
  }

  /**
   * Bytes from the far end. Blocks while the emulator is behind. Written in pieces
   * smaller than the queue, each followed by a wake-up: one write larger than the queue
   * would wait for a reader that has not been told there is anything to read.
   */
  public void receive(byte[] data) {
    for (int at = 0; at < data.length && mRunning; at += CHUNK) {
      if (!mProcessToTerminalIOQueue.write(data, at, Math.min(CHUNK, data.length - at))) return;
      mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
    }
  }

  @Override
  void cleanupResources(int exitStatus) {
    synchronized (this) {
      mShellPid = -1;
      mShellExitStatus = exitStatus;
    }
    finishIfRunning();
  }

  @Override
  public void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
    if (mEmulator == null) return;
    mEmulator.resize(columns, rows, cellWidthPixels, cellHeightPixels);
    Remote remote = mRemote;
    if (remote != null && mRunning) remote.resize(columns, rows);
  }

  @Override
  public void write(byte[] data, int offset, int count) {
    if (mRunning && count > 0) mTerminalToProcessIOQueue.write(data, offset, count);
  }

  @Override
  public synchronized boolean isRunning() { return mRunning; }

  /** Stop, keeping what is on screen. */
  @Override
  public void finishIfRunning() {
    if (!mRunning) return;
    mRunning = false;
    mTerminalToProcessIOQueue.close();
    mProcessToTerminalIOQueue.close();
    Remote remote = mRemote;
    if (remote != null) remote.close();
  }
}
