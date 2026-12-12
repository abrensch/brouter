package btools.mapaccess;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Minimal Dijkstra router for tests.
 *
 * Cost is just the distance, one-way restrictions and turn restrictions are ignored.
 * <p>
 * Peculiarities compared to a textbook Dijkstra:
 * <ul>
 * <li><b>Links are the logical Dijkstra nodes.</b> A path-head does not stand for
 * "a node was reached" but for "a link was traversed to reach this node".
 * That's a precondition for a router that considers turn cost or initial cost.</li>
 *
 * <li><b>There is no closed set.</b> Instead of remembering settled nodes, a link is
 * removed from the graph ({@link GraphNode#unlinkLink}) when its path is popped from the open set.
 * Popping happens in cost order, so the first path popped for a link is the cheapest one;
 * later paths over the same link in the same direction find it gone and are skipped.
 * A node can thus be visited several times, but each link only once, which is what
 * makes the search terminate. This also means the graph is consumed by the search.</li>
 *
 * <li><b>Crosspoint injection replaces start/end position handling.</b> The crosspoints of
 * both waypoints (usually not part of the persisted graph) are inserted into the graph as
 * real nodes by the {@link WaypointInserter}, splitting the links they are located on.
 * The router therefore starts and ends on ordinary graph nodes and needs no special
 * handling of the exact start and end positions in the middle of a link.</li>
 * </ul>
 */
public class SimpleDijkstra
{
  /**
   * A path-head: the node reached, the accumulated cost and
   * the path it was reached from (null for the start).
   */
  private static final class SimplePath
  {
    final GraphNode node;
    final GraphLink link;
    final int cost;
    final SimplePath origin;
    SimplePath( GraphNode node, GraphLink link, int cost, SimplePath origin )
    {
      this.node = node;
      this.link = link;
      this.cost = cost;
      this.origin = origin;
    }
  }

  private final List<GraphNode> route = new ArrayList<>();

  /**
   * @param graphProvider the graph data provider
   * @param startWp    the matched start waypoint
   * @param endWp      the matched end waypoint
   */
  public SimpleDijkstra( GraphProvider graphProvider, MatchedWaypoint startWp, MatchedWaypoint endWp )
  {
    // make the start- and end-crosspoints real network nodes
    Map<Long, GraphNode> nodes = new WaypointInserter(graphProvider, Arrays.asList(startWp, endWp )).getInsertedNodes();
    GraphNode startNode = nodes.get( startWp.crossPoint.getIdFromPos());
    GraphNode endNode = nodes.get(endWp.crossPoint.getIdFromPos());

    // seed the open set with the start node
    SortedHeap<SimplePath> openSet = new SortedHeap<>();
    openSet.add( 0, new SimplePath( startNode, null, 0, null ) );

    for ( ;; ) { // start processing the openSet
      SimplePath path = openSet.popLowestKeyValue();
      if ( path == null )
      {
        break;
      }
      if ( path.link != null && !path.origin.node.unlinkLink( path.link )) {
        continue; // already removed by another path
      }
      GraphNode n = path.node;
      if ( n == endNode )
      {
        // we found it, now reconstruct the route from the path
        for ( SimplePath p = path; p != null; p = p.origin )
        {
          route.add( p.node );
        }
        Collections.reverse( route );
        break;
      }
      graphProvider.expandNode( n );
      for ( GraphLink l = n.firstLink; l != null; l = l.getNext( n ) )
      {
        GraphNode t = l.getTarget( n );
        int cost = path.cost + n.calcDistance( t );
        SimplePath np = new SimplePath( t, l, cost, path );
        openSet.add( cost, np );
      }
    }
  }

  /**
   * @return the nodes from start to end (inclusive), or an empty list if there is no route
   */
  public List<GraphNode> getRoute()
  {
    return route;
  }
}
