package btools.router;

import btools.mapaccess.GraphNode;

/**
 * A node with a name and a radius, used for waypoints and nogo areas.
 *
 * @author ab
 */
public class GraphNodeNamed extends GraphNode {
  /** The name of the node. */
  public String name;
  /** The radius of a nogo point in meters. */
  public double radius;

  /**
   * @param iLon the integer longitude
   * @param iLat the integer latitude
   */
  public GraphNodeNamed(int iLon, int iLat) {
    super(iLon, iLat);
  }

  /**
   * Creates a named node at the position of the given node.
   *
   * @param n the node to take the position from
   */
  public GraphNodeNamed(GraphNode n) {
    super(n.iLon, n.iLat);
  }

  @Override
  public String toString() {
    return iLon + "," + iLat + "," + name;
  }

}
