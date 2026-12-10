package btools.mapaccess;

/**
 * Container for a link between two nodes.
 * <p>
 * A link is bidirectional and logically knows only its target, but for the
 * reverse direction source and target are swapped. The chain pointers are
 * kept per direction in the same way.
 *
 * @author ab
 */
public class GraphLink {
  /**
   * The description bitmap contains the waytags (valid for both directions)
   */
  public byte[] wayDescription;

  // a link logically knows only its target, but for the reverse link, source and target are swapped
  /** The logical source node of the link. */
  protected GraphNode sourceNode;
  /** The logical target node of the link. */
  protected GraphNode targetNode;

  // same for the next-link-for-node pointer: previous applies to the reverse link
  /** Next link in the chain of the target node (the reverse direction). */
  protected GraphLink previous;
  /** Next link in the chain of the source node. */
  protected GraphLink next;

  /** Creates an unused link, to be filled by {@link GraphNode#createLink}. */
  protected GraphLink() {
  }

  /**
   * Creates a link between the given nodes, without adding it to the nodes' link chains.
   *
   * @param source the source node
   * @param target the target node
   */
  public GraphLink(GraphNode source, GraphNode target) {
    sourceNode = source;
    targetNode = target;
  }

  /**
   * Get the relevant target-node for the given source
   *
   * @param source one of the two nodes of this link
   * @return the node on the other end of the link
   */
  public final GraphNode getTarget(GraphNode source) {
    return targetNode != source && targetNode != null ? targetNode : sourceNode;
  }

  /**
   * Get the relevant next-pointer for the given source
   *
   * @param source one of the two nodes of this link
   * @return the next link in the chain of the given node, or null at the end of the chain
   */
  public final GraphLink getNext(GraphNode source) {
    return targetNode != source && targetNode != null ? next : previous;
  }

  /**
   * Set the relevant next-pointer for the given source
   *
   * @param source one of the two nodes of this link
   * @param n      the link to chain after this one for the given node
   */
  protected final void setNext(GraphNode source, GraphLink n) {
    if (targetNode != source && targetNode != null) {
      next = n;
    } else {
      previous = n;
    }
  }

  /**
   * Reset this link for the given direction
   *
   * @param source the node whose side of the link is cleared
   * @return the next-in-chain link for the given source, or null if this was the last link
   */
  protected final GraphLink clear(GraphNode source) {
    GraphLink n;
    if (targetNode != null && targetNode != source) {
      n = next;
      next = null;
      targetNode = null;
    } else if (sourceNode != null && sourceNode != source) {
      n = previous;
      previous = null;
      sourceNode = null;
    } else {
      throw new IllegalArgumentException("internal error: clear: bad source");
    }
    if (sourceNode == null && targetNode == null) {
      wayDescription = null;
    }
    return n;
  }

  /**
   * @param source one of the two nodes of this link
   * @return true if the logical direction of the link points to the given node, so the link is a reverse link as seen from it
   */
  public final boolean isReverse(GraphNode source) {
    return sourceNode != source && sourceNode != null;
  }


  /**
   * @return true if the link is not (or no longer) used by any node
   */
  public final boolean isLinkUnused() {
    return sourceNode == null && targetNode == null;
  }
}
