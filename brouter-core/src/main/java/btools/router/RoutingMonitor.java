package btools.router;

/**
 * Callback interface between the routing engine and its environment
 * (e.g. the server): cancellation and logging.
 */
public interface RoutingMonitor {

  /**
   * Monitor that never terminates and logs nothing.
   */
  RoutingMonitor NONE = new RoutingMonitor() {
    @Override
    public boolean isTerminated() {
      return false;
    }

    @Override
    public void logError(String message, Throwable cause) {
    }
  };

  /**
   * @return true if the running routing operation shall be aborted
   */
  boolean isTerminated();

  /**
   * Log a technical (non end-user) error, including its stack trace.
   */
  void logError(String message, Throwable cause);
}

