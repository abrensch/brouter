package btools.mapaccess;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WaypointInserter is used to insert the crosspoints of 1..n waypoints
 * (e.g. start- and end-nodes) into the graph.
 * <p>
 * Every link between the two nodes a matched waypoint is located on
 * is connected to the crosspoint node (parallel links = 2-node-loops).
 *
 * WaypointInserter maintains position uniqueness, so it does not
 * create new network nodes if the persisted graph knows that position.
 *
 * @author ab
 */
public class WaypointInserter {

  private final Map<Long, GraphNode> insertedNodes = new LinkedHashMap<>();

  /**
   * Insert the crosspoints of the given waypoints into the graph.
   *
   * @param graphProvider the graph data provider
   * @param waypoints     the matched waypoints (1..n)
   */
  public WaypointInserter(GraphProvider graphProvider, List<MatchedWaypoint> waypoints) {
    // start from an empty graph, which guarantees unique nodes per position
    graphProvider.clean();

    // group the waypoints by the two nodes of the matched segment
    Map<String, List<MatchedWaypoint>> groups = new LinkedHashMap<>();
    for (MatchedWaypoint wp : waypoints) {
      groups.computeIfAbsent(twoNodeKey(wp.node1, wp.node2), k -> new ArrayList<>()).add(wp);
    }

    // resolve all graph nodes first, so identical positions share one object
    // (expanding drops ghost crosspoints from the provider, so keep our own references)
    Map<Long, GraphNode> nodes = new HashMap<>();
    for (MatchedWaypoint wp : waypoints) {
      for (GraphNode t : new GraphNode[]{wp.node1, wp.node2, wp.crossPoint}) {
        nodes.put(t.getIdFromPos(), graphProvider.getGraphNode(t));
      }
    }

    // expand including the crosspoints (usually not part of persisted graph!)
    for (GraphNode n : nodes.values()) {
      graphProvider.expandNode(n); // a pure crosspoint just becomes a non-hollow ghost
    }

    for (List<MatchedWaypoint> group : groups.values()) {
      MatchedWaypoint first = group.get(0);
      GraphNode n1 = nodes.get(first.node1.getIdFromPos());
      GraphNode n2 = nodes.get(first.node2.getIdFromPos());

      List<GraphNode> splitNodes = new ArrayList<>();
      for (MatchedWaypoint wp : group) {
        GraphNode cp = nodes.get(wp.crossPoint.getIdFromPos());
        if (!splitNodes.contains(cp)) {
          splitNodes.add(cp);
        }
      }
      insertNodesBetween(n1, n2, splitNodes.toArray(new GraphNode[0]));
    }
  }

  private static String twoNodeKey( GraphNode a, GraphNode b ) {
    long la = a.getIdFromPos();
    long lb = b.getIdFromPos();
    return la < lb ? la + "_" + lb : lb + "_" + la;
  }

  /**
   * Get the nodes this inserter inserted into the graph, by position id
   * (see {@link GraphNode#getIdFromPos()}), which is unique per node.
   *
   * @return the inserted nodes by position id
   */
  public Map<Long, GraphNode> getInsertedNodes()
  {
    return insertedNodes;
  }

  // insert a waypoint into all links a-b
  private void insertNodesBetween(GraphNode n1, GraphNode n2, GraphNode[] splitNodes) {
    for (GraphLink link : linksBetween(n1, n2)) {
      insertNodesIntoLink(n1, link, splitNodes);
    }
  }

  /**
   * Inserts the given split nodes into a link, ordered by distance from n.
   * The link must be a link of n, and the split nodes must lie on it.
   *
   * @param n          one of the two nodes the link connects
   * @param link       the link to split
   * @param splitNodes the nodes to insert (only the positions are used)
   */
  private void insertNodesIntoLink(GraphNode n, GraphLink link, GraphNode[] splitNodes)
  {
    SortedHeap<GraphNode> sortedNodes = new SortedHeap<>();
    for ( GraphNode sn : splitNodes )
    {
      sortedNodes.add( n.calcDistance( sn ), sn );
    }
    for ( ; ; )
    {
      GraphNode splitNode = sortedNodes.popLowestKeyValue();
      if ( splitNode == null )
      {
        break;
      }
      GraphLink rest = insertNodeIntoLink( n, link, splitNode );
      if ( rest != null ) {
        // the link was split, so the remaining nodes go into the rest link
        link = rest;
        n = splitNode;
      }
      GraphNode known = insertedNodes.put(splitNode.getIdFromPos(), splitNode);
      if (known != null && known != splitNode) {
        throw new IllegalStateException("duplicate node object for position " + splitNode);
      }
    }
  }

  /**
   * Insert a node into the given link
   *
   * @param n           any one of the two nodes the link connects
   * @param link        the link to split
   * @param splitNode   the node to insert (a graph node, its position is on the link)
   * @return the link between splitNode and the other end of the original link (t),
   *         or null if splitNode is n or t (nothing inserted)
   */
  private GraphLink insertNodeIntoLink(GraphNode n, GraphLink link, GraphNode splitNode) {

    GraphNode t = link.getTarget(n);
    boolean reverse = link.isReverse(n);
    byte[] wayDescription = link.wayDescription;

    if (splitNode == n || splitNode == t) {
      return null;
    }

    // remove the link
    n.unlinkLink(link);
    t.unlinkLink(link);

    // elevation interpolation, unless the node knows its elevation
    if (splitNode.sElev == GraphNode.NO_ELEV && n.sElev != GraphNode.NO_ELEV && t.sElev != GraphNode.NO_ELEV) {
      double f = n.calcDistance( splitNode ) / (double)n.calcDistance( t );
      splitNode.sElev = (short) (n.sElev * (1. - f) + t.sElev * f);
    }

    GraphLink rest;
    if (reverse) {
      rest = t.createLink(wayDescription, splitNode);
      splitNode.createLink(wayDescription, n);
    } else {
      n.createLink(wayDescription, splitNode);
      rest = splitNode.createLink(wayDescription, t);
    }

    // check if we tampered with a TR
    checkTrPairing(n, t, splitNode);
    checkTrPairing(t, n, splitNode);

    return rest;
  }

  private void checkTrPairing(GraphNode n1, GraphNode n2, GraphNode n3) {

    boolean n1n2StillConnected = false;
    for (GraphLink l = n1.firstLink; l != null; l = l.getNext(n1)) {
      if (l.getTarget(n1) == n2) {
        n1n2StillConnected = true;
      }
    }

    for (TurnRestriction tr = n1.firstRestriction; tr != null; tr = tr.next) {
      boolean fromMatch = tr.fromLon == n2.iLon && tr.fromLat == n2.iLat;
      boolean toMatch = tr.toLon == n2.iLon && tr.toLat == n2.iLat;
      if (fromMatch || toMatch) {
        if (n1n2StillConnected) {
          n1.addTurnRestriction(tr.createCopy());
        }
        if (fromMatch) {
          tr.fromLon = n3.iLon;
          tr.fromLat = n3.iLat;
        }
        if (toMatch) {
          tr.toLon = n3.iLon;
          tr.toLat = n3.iLat;
        }
      }
    }
  }

  private static List<GraphLink> linksBetween(GraphNode a, GraphNode b) {
    List<GraphLink> links = new ArrayList<>();
    for (GraphLink l = a.firstLink; l != null; l = l.getNext(a)) {
      GraphNode target = l.getTarget(a);
      if (target == b) {
        links.add(l);
      }
    }
    return links;
  }
}
