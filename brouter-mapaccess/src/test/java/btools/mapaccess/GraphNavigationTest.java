package btools.mapaccess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Basic graph navigation on GraphNode / GraphLink / TurnRestriction,
 * The graph is build in memory and persisted to a temp file.
 */
public class GraphNavigationTest {

  // temporary directory, deleted automatically after each test
  @Rule
  public TemporaryFolder tmpDir = new TemporaryFolder();

  private static final byte[] WAY = new byte[] { 1 }; // just any description
  private static final byte[] WAY2 = new byte[] { 2 }; // another one

  private static GraphNode node(int lon, int lat) {
    return new GraphNode(180000000 + lon, 90000000 + lat);
  }

  @Test
  public void navigateRing() {
    int nodeCount = 100;
    GraphNode start = createRing(nodeCount);
    assertEquals(nodeCount, navigateRing(start, false, false, null).size() );
    assertEquals(nodeCount, navigateRing(start, true, false, null).size() );
  }

  @Test
  public void serializeDeserializeRing() throws IOException
  {
    serializeDeserializeRing( 2 ); // test 2-node loop
    serializeDeserializeRing( 100 );
  }

  @Test
  public void serializeDeserializeNodeBits() throws IOException {
    GraphNode start = createRing(2);
    start.setBits(0x20 | 0x100);
    start.setHollow();

    File segmentDir = tmpDir.newFolder("segments-bits");
    new GraphFile(new File(segmentDir, "E0_N0.gd5")).createWithNodes(
      navigateRing(start, false, false, null), 180000000, 90000000, 5, 160);

    try (GraphProvider graphProvider = new GraphProvider(segmentDir, "gd5", null)) {
      GraphNode decoded = graphProvider.getGraphNode(start);
      graphProvider.expandNode(decoded);
      assertEquals(0x20 | 0x100, decoded.getBits());
    }
  }

  @Test
  public void hollowStateIsSeparateFromBits() {
    GraphNode node = node(0, 0);
    assertEquals(0, node.getBits());
    node.setHollow();
    assertEquals(0, node.getBits());
    assertEquals(true, node.isHollow());
    node.clearHollow();
    assertEquals(false, node.isHollow());
  }

  @Test(expected = IllegalArgumentException.class)
  public void setBitsRejectsReservedHollowBit() {
    node(0, 0).setBits(1 << 15);
  }

  @Test(expected = IllegalArgumentException.class)
  public void hasBitsRejectsReservedHollowBit() {
    node(0, 0).hasBits(1 << 15);
  }

  @Test(expected = IllegalArgumentException.class)
  public void clearBitsRejectsReservedHollowBit() {
    node(0, 0).clearBits(1 << 15);
  }

  private void serializeDeserializeRing(int nodeCount) throws IOException
  {
    GraphNode start = createRing(nodeCount);

    // write the nodes into a file
    File segmentDir = tmpDir.newFolder("segments" + nodeCount);
    new GraphFile(new File(segmentDir, "E0_N0.gd5")).createWithNodes(
      navigateRing( start, false, false, null ), 180000000, 90000000, 5, 160 );

    // now recover the ring from the file and navigate again
    try (GraphProvider graphProvider = new GraphProvider(segmentDir, "gd5", null)) {
      checkRecoveredRing(start, nodeCount, graphProvider);
    }
  }

  @Test
  public void serializeDeserializeRingOneDegreeFile() throws IOException
  {
    int nodeCount = 1000;
    GraphNode start = createRing(nodeCount);

    File segmentDir = tmpDir.newFolder("segments-gd1");
    new GraphFile(new File(segmentDir, "E0_N0.gd1")).createWithNodes(
      navigateRing( start, false, false, null ), 180000000, 90000000, 1, 32 );

    try (GraphProvider graphProvider = new GraphProvider(segmentDir, "gd1", null)) {
      checkRecoveredRing(start, nodeCount, graphProvider);
    }
  }

  @Test
  public void serializeDeserializeRingWorldFile() throws IOException
  {
    int nodeCount = 1000;
    GraphNode start = createRing(nodeCount);

    // one world, one file: the base is the south-west corner of the world
    File segmentDir = tmpDir.newFolder("segments-gd360");
    new GraphFile(new File(segmentDir, "W180_S90.gd360")).createWithNodes(
      navigateRing( start, false, false, null ), 0, 0, 360, 360 );

    try (GraphProvider graphProvider = new GraphProvider(segmentDir, "gd360", null)) {
      checkRecoveredRing(start, nodeCount, graphProvider);
    }
  }

  private void checkRecoveredRing(GraphNode start, int nodeCount, GraphProvider graphProvider)
  {
    // .. match a point near the start node
    MatchedWaypoint mwp = new MatchedWaypoint();
    mwp.waypoint = new GraphNode(start.iLon, start.iLat + 500 );
    mwp.name = "some point near the start";
    List<MatchedWaypoint> matchedWaypoints = new ArrayList<>();
    matchedWaypoints.add(mwp);
    graphProvider.matchWaypointsToNodes( matchedWaypoints, 1000., 1, null );
    assertNotNull( "start node not matched", mwp.node1 );

    // the matcher only delivers position templates, not graph nodes.
    // before turning that into a (hollow) graph node, reset the graph provider
    graphProvider.clean();
    GraphNode decodedStart = graphProvider.getGraphNode( mwp.node1 );

    // result should be a navigable ring again (supported by the graph provider)
    assertEquals(nodeCount, navigateRing(decodedStart, false, false, graphProvider).size() );
    assertEquals(nodeCount, navigateRing(decodedStart, true, false, graphProvider).size() );

    // navigate again, unlinking the links after reading
    assertEquals(  2, decodedStart.linkCount());
    assertEquals(nodeCount, navigateRing(decodedStart, false, true, graphProvider).size() );
    assertEquals(  1, decodedStart.linkCount());
    assertEquals(nodeCount, navigateRing(decodedStart, true, true, graphProvider).size() );
    assertEquals(  0, decodedStart.linkCount());

  }


  private GraphNode createRing ( int nodeCount ) {
    // create a ring around a tile-crossing, so that we can test the hollow node handling
    GraphNode last = null;
    GraphNode first = null;
    double angleStep = 2.0 * Math.PI / nodeCount;
    int tileSize = 1000000 / 32;
    for ( int i = 0; i < nodeCount; i++ )
    {
      double angle = i * angleStep;
      GraphNode n = node( (int)(tileSize + 1000*Math.cos(angle)), (int)(tileSize + 1000*Math.sin(angle)) );
      if ( last != null )
      {
        last.createLink( i % 5 == 0 ? WAY2 : WAY, n );
      }
      if ( first == null )
      {
        first = n;
      }
      last = n;
    }
    last.createLink( WAY, first );
    return first;
  }

    private List<GraphNode> navigateRing ( GraphNode start,boolean reverse, boolean burnAfterRead, GraphProvider graphProvider )
    {
      List<GraphNode> result = new ArrayList<>();
      GraphNode n = start;
      while ( result.size() < 10000 )
      {
        if ( graphProvider != null )
        {
          graphProvider.expandNode( n );
        }
        result.add( n );
        GraphLink l = searchLink( n, reverse );
        GraphNode nextNode = l.getTarget( n );
        if ( burnAfterRead )
        {
          n.unlinkLink( l );
        }
        n = nextNode;
        if ( n == start )
        {
          return result;
        }
      }
      throw new IllegalStateException( "ring not closed" );
    }

    private GraphLink searchLink ( GraphNode n,boolean reverse)
    {
      GraphLink result = null;
      GraphLink l = n.firstLink;
      while ( l != null )
      {
        if ( l.isReverse( n ) == reverse )
        {
          if ( result != null )
          {
            throw new IllegalStateException( "multiple links for direction: " + reverse );
          }
          result = l;
        }
        l = l.getNext( n );
      }
      if ( result == null )
      {
        throw new IllegalStateException( "no link found for direction: " + reverse );
      }
      return result;
    }
  }
