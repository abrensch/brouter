package btools.mapaccess;

/**
 * Container for a node.s
 * <p>
 * Inheriting from GraphLink is just technical inheritance
 * to keep the memory footprint of the Graph small
 *
 * @author ab
 */
public class GraphNode extends GraphLink {
  /**
   * The longitude in micro-degrees, shifted by 180 degrees (0...359999999)
   */
  public final int iLon;

  /**
   * The latitude in micro-degrees, shifted by 90 degrees (0...179999999)
   */
  public final int iLat;

  /**
   * The elevation in quarter meters (Short.MIN_VALUE if unknown)
   */
  public short sElev = NO_ELEV;

  /**
   * The links to other nodes
   */
  public GraphLink firstLink;

  /**
   * The node-tags, if any
   */
  public byte[] nodeDescription;

  /**
   * generic 16 bits-field. Only te MSB (0x8000) is used
   * by the map access layer as the hollow bit. The other
   * 15 bits are free to be used by applications.
   */
  private short bits;


  /**
   * The turn restrictions with this node as via-node, if any
   */
  public TurnRestriction firstRestriction;

  /** Elevation value for an unknown elevation. */
  public final static short NO_ELEV = Short.MIN_VALUE;

  private static final int HOLLOW_BIT = 1 << 15;
  private static final int PERSISTED_BITS_MASK = 0x7fff;


  /**
   * @param mask the bit mask to check
   * @return true if at least one of the bits in the mask is set
   */
  public boolean hasBits( int mask ) {
    validateBitsMask(mask);
    return (bits & mask ) != 0;
  }

  /**
   * @param mask the bits to set
   */
  public void setBits( int mask ) {
    validateBitsMask(mask);
    bits |= mask;
  }

  /**
   * @return the lower 15 bits; the MSB is reserved for the hollow state
   */
  public int getBits() {
    return bits & PERSISTED_BITS_MASK;
  }

  private static void validateBitsMask(int mask) {
    if ((mask & ~PERSISTED_BITS_MASK) != 0) {
      throw new IllegalArgumentException("only the lower 15 bits are available; hollow state is managed separately");
    }
  }

  final void setHollow() {
    bits |= HOLLOW_BIT;
  }

  final void clearHollow() {
    bits &= ~HOLLOW_BIT;
  }

  /**
   * @param mask the bits to clear
   */
  public void clearBits( int mask ) {
    validateBitsMask(mask);
    bits &= ~mask;
  }

  /**
   * Adds a turn restriction to this node (as via-node).
   *
   * @param tr the turn restriction to add
   */
  public void addTurnRestriction(TurnRestriction tr) {
    tr.next = firstRestriction;
    firstRestriction = tr;
  }


  /**
   * Creates a node at the given position.
   *
   * @param iLon the longitude in micro-degrees, shifted by 180 degrees (0...359999999)
   * @param iLat the latitude in micro-degrees, shifted by 90 degrees (0...179999999)
   * @throws IllegalArgumentException if a coordinate is out of range
   */
  public GraphNode(int iLon, int iLat) {
    if (iLon < 0 || iLon >= 360000000) {
      throw new IllegalArgumentException("iLon out of range (0...359999999): " + iLon);
    }
    if (iLat < 0 || iLat >= 180000000) {
      throw new IllegalArgumentException("iLat out of range (0...179999999): " + iLat);
    }
    this.iLon = iLon;
    this.iLat = iLat;
  }

  /**
   * Creates a node at the position encoded in the given id.
   *
   * @param id the node id, see {@link #idFromPos(int, int)}
   * @throws IllegalArgumentException if the id contains an out-of-range coordinate
   */
  public GraphNode(long id) {
    this((int) (id >> 32), (int) (id & 0xffffffffL));
  }

  /**
   * @return the number of links of this node
   */
  public int linkCount() {
    int cnt = 0;
    GraphLink l = firstLink;
    while ( l != null ) {
      cnt++;
      l = l.getNext(this);
    }
    return cnt;
  }

  /**
   * Find any link to the given position.
   *
   * @param targetLon the integer longitude of the target position
   * @param targetLat the integer latitude of the target position
   * @return the first link found, or null if none exists
   */
  public GraphLink anyLinkForTarget( int targetLon, int targetLat ) {
    for (GraphLink l = firstLink; l != null; l = l.getNext(this)) {
      GraphNode t = l.getTarget(this);
      if (t.iLon == targetLon && t.iLat == targetLat) {
        return l;
      }
    }
    return null;
  }

  /**
   * Create a link to the specified target node.
   * The link is bidirectional, but has a logical direction
   * pointing from this node to the target node, so for the reverse
   * direction e.g. the one-way information in the given wayDescription
   * must be inverted.
   *
   * There's technical inheritance between GraphNode and GraphLink, so if
   * one of this or the target node has it's "own" link yet unused, then
   * this is used instead of creating a new GraphLink instance. This way
   * a linear chain of nodes connected by links uses just one object
   * instance per node.
   *
   * @param wayDescription the way description for the link
   * @param target the target node to link to
   * @return the created GraphLink instance
   */
  public GraphLink createLink(byte[] wayDescription, GraphNode target) {

    if ( target == this ) {
      throw new RuntimeException(" self ref!");
    }
    GraphLink link = isLinkUnused() ? this : (target.isLinkUnused() ? target : new GraphLink() );
    link.wayDescription = wayDescription;
    link.sourceNode = this;
    link.targetNode = target;
    link.next = firstLink;
    link.previous = target.firstLink;
    target.firstLink = link;
    firstLink = link;
    return link;
  }

  /**
   * @param p the other node
   * @return the distance to the other node in meters, at least 1
   */
  public final int calcDistance(GraphNode p) {
    return (int) Math.max(1.0, Math.round(CheapRuler.distance(iLon, iLat, p.iLon, p.iLat)));
  }

  /**
   * @return the node's position, formatted relative to the 0/0 position
   */
  @Override
  public String toString() {
    return "n_" + (iLon - 180000000) + "_" + (iLat - 90000000);
  }


  /**
   * @return true if this is a hollow node, which means only its position is known
   */
  public final boolean isHollow() {
    return (bits & HOLLOW_BIT) != 0;
  }

  /**
   * The unique id of this node, derived from its position.
   *
   * @return the node id
   */
  public final long getIdFromPos() {
    return idFromPos(iLon, iLat);
  }

  /**
   * Removes this node from the graph by unlinking all links to non-hollow targets
   * (both sides). Does nothing for a hollow node.
   */
  public void vanish() {
    if (!isHollow()) {
      GraphLink l = firstLink;
      while (l != null) {
        GraphNode target = l.getTarget(this);
        GraphLink nextLink = l.getNext(this);
        if (!target.isHollow()) {
          unlinkLink(l);
          target.unlinkLink(l);
        }
        l = nextLink;
      }
    }
  }

  /**
   * Remove the given link from the link chain of <b>this</b> node only (one-sided unlink).
   * The chain is searched first, the link is only modified if it was found.
   * The caller is responsible to also unlink it from the other node.
   *
   * @param link the link to remove
   * @return true if the link was in this node's chain and has been removed, false otherwise
   */
  public final boolean unlinkLink(GraphLink link) {
    GraphLink prev = null;
    for (GraphLink l = firstLink; l != null; prev = l, l = l.getNext(this)) {
      if (l == link) {
        GraphLink n = link.clear(this);
        if (prev == null) {
          firstLink = n;
        } else {
          prev.setNext(this, n);
        }
        return true;
      }
    }
    return false;
  }


  /**
   * The unique id for the given position (also used as map key).
   *
   * @param iLon the integer longitude
   * @param iLat the integer latitude
   * @return the id, with the longitude in the upper and the latitude in the lower 32 bits
   */
  public static long idFromPos(int iLon, int iLat) {
    return ((long) iLon << 32) | (iLat & 0xFFFFFFFFL);
  }
}
