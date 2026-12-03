package btools.router;

import java.util.Set;

/**
 * Thrown when a search ended within a small, closed set of nodes (routing island).
 * Carries the ids of the nodes of that island.
 */
public class RoutingIslandException extends RuntimeException {
  private final Set<Long> islandNodes;

  public RoutingIslandException(Set<Long> islandNodes) {
    this.islandNodes = islandNodes;
  }

  public Set<Long> getIslandNodes() {
    return islandNodes;
  }
}
