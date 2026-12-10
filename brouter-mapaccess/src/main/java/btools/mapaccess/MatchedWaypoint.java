package btools.mapaccess;

/**
 * Information on a waypoint matched to the graph: the link (node1-node2)
 * it was matched to and the position on that link that is closest to the waypoint.
 *
 * @author ab
 */
public final class MatchedWaypoint {
  /** Start node of the matched link segment (position only). */
  public GraphNode node1;
  /** End node of the matched link segment (position only). */
  public GraphNode node2;
  /** The point on the matched segment that is closest to the waypoint. */
  public GraphNode crossPoint;
  /** The original waypoint position. */
  public GraphNode waypoint;
  /** Waypoint name, used in error messages. */
  public String name;
  /**
   * Distance in meter between waypoint and crossPoint. Before matching this is the
   * maximum search distance and while matching it is the best distance found so far.
   */
  public double radius;
}
