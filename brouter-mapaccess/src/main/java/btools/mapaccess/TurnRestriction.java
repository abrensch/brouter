package btools.mapaccess;

/**
 * Container for a turn restriction, stored as a chained list at its via-node.
 * Positions are given as integer longitude/latitude of the neighbour nodes.
 *
 * @author ab
 */
public class TurnRestriction {
  /** True for a mandatory ("only") restriction, false for a prohibitory ("no") restriction. */
  public boolean isPositive;
  /** Bit mask of the exempted vehicle types, see {@link #exceptBikes()} and {@link #exceptMotorcars()}. */
  public short exceptions;

  /** Integer longitude of the from-node. */
  public int fromLon;
  /** Integer latitude of the from-node. */
  public int fromLat;

  /** Integer longitude of the to-node. */
  public int toLon;
  /** Integer latitude of the to-node. */
  public int toLat;

  /** The next restriction at the same via-node. */
  public TurnRestriction next;

  /**
   * @return true if bikes are exempted from this restriction
   */
  public boolean exceptBikes() {
    return (exceptions & 1) != 0;
  }

  /**
   * @return true if motorcars are exempted from this restriction
   */
  public boolean exceptMotorcars() {
    return (exceptions & 2) != 0;
  }

  /**
   * Checks a turn against a list of restrictions. The turn is forbidden if there
   * is a matching prohibitory restriction, or a mandatory restriction for the from-position
   * that does not lead to the to-position.
   *
   * @param first    the first restriction of the via-node, may be null
   * @param fromLon  integer longitude of the from-node
   * @param fromLat  integer latitude of the from-node
   * @param toLon    integer longitude of the to-node
   * @param toLat    integer latitude of the to-node
   * @param bikeMode true if routing for bikes (restrictions exempting bikes are ignored)
   * @param carMode  true if routing for motorcars (restrictions exempting motorcars are ignored)
   * @return true if the turn is forbidden
   */
  public static boolean isTurnForbidden(TurnRestriction first, int fromLon, int fromLat, int toLon, int toLat, boolean bikeMode, boolean carMode) {
    boolean hasAnyPositive = false;
    boolean hasPositive = false;
    boolean hasNegative = false;
    TurnRestriction tr = first;
    while (tr != null) {
      if ((tr.exceptBikes() && bikeMode) || (tr.exceptMotorcars() && carMode)) {
        tr = tr.next;
        continue;
      }
      if (tr.fromLon == fromLon && tr.fromLat == fromLat) {
        if (tr.isPositive) {
          hasAnyPositive = true;
        }
        if (tr.toLon == toLon && tr.toLat == toLat) {
          if (tr.isPositive) {
            hasPositive = true;
          } else {
            hasNegative = true;
          }
        }
      }
      tr = tr.next;
    }
    return !hasPositive && (hasAnyPositive || hasNegative);
  }

  /**
   * @return a copy of this restriction, not linked to any other restriction
   */
  public TurnRestriction createCopy() {
    TurnRestriction tr = new TurnRestriction();
    tr.isPositive = isPositive;
    tr.exceptions = exceptions;
    tr.fromLon = fromLon;
    tr.fromLat = fromLat;
    tr.toLon = toLon;
    tr.toLat = toLat;
    return tr;
  }

  @Override
  public String toString() {
    return "pos=" + isPositive + " fromLon=" + fromLon + " fromLat=" + fromLat + " toLon=" + toLon + " toLat=" + toLat;
  }

}
