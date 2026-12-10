package btools.mapaccess;

/**
 * Memory efficient and lightning fast heap to get the lowest-key value of a set of key-object pairs
 *
 * @author ab
 */
public final class SortedHeap<V> {
  private int size;
  private SortedBin first;
  private SortedBin second;
  private SortedBin firstNonEmpty;

  /** Creates an empty heap. */
  public SortedHeap() {
    clear();
  }

  /**
   * Removes and returns the value with the lowest key.
   *
   * @return the value with the lowest key, or null if the heap is empty
   */
  public V popLowestKeyValue() {
    if (firstNonEmpty == null) {
      return null;
    }
    size--;
    SortedBin minBin = firstNonEmpty.getMinBin();
    return (V) minBin.dropLowest();
  }

  private static final class SortedBin {
    SortedHeap parent;
    SortedBin next;
    SortedBin nextNonEmpty;
    int binSize;
    long[] al; // key array
    Object[] vla; // value array
    long lv; // low value
    int lp; // low pointer

    SortedBin(int binSize, SortedHeap parent) {
      this.binSize = binSize;
      this.parent = parent;
      al = new long[binSize];
      vla = new Object[binSize];
      lp = binSize;
    }

    SortedBin next() {
      if (next == null) {
        next = new SortedBin(binSize << 1, parent);
      }
      return next;
    }

    Object dropLowest() {
      int lpOld = lp;
      if (++lp == binSize) {
        unlink();
      } else {
        lv = al[lp];
      }
      Object res = vla[lpOld];
      vla[lpOld] = null;
      return res;
    }

    void unlink() {
      SortedBin neBin = parent.firstNonEmpty;
      if (neBin == this) {
        parent.firstNonEmpty = nextNonEmpty;
        return;
      }
      for (; ; ) {
        SortedBin next = neBin.nextNonEmpty;
        if (next == this) {
          neBin.nextNonEmpty = nextNonEmpty;
          return;
        }
        neBin = next;
      }
    }

    void add(long key, Object value) {
      int p = lp;
      for (; ; ) {
        if (p == binSize || key < al[p]) {
          al[p - 1] = key;
          vla[p - 1] = value;
          lv = al[--lp];
          return;
        }
        al[p - 1] = al[p];
        vla[p - 1] = vla[p];
        p++;
      }
    }

    SortedBin getMinBin() {
      SortedBin minBin = this;
      for (SortedBin bin = nextNonEmpty; bin != null; bin = bin.nextNonEmpty) {
        if (bin.lv < minBin.lv) {
          minBin = bin;
        }
      }
      return minBin;
    }
  }

  /**
   * add a key value pair to the heap
   *
   * @param key   the key to insert
   * @param value the value to insert object
   */
  public void add(long key, V value) {
    size++;

    if (first.lp == 0 && second.lp == 0) { // both full ?
      sortUp();
    }
    if (first.lp > 0) {
      first.add(key, value);
      if (firstNonEmpty != first) {
        first.nextNonEmpty = firstNonEmpty;
        firstNonEmpty = first;
      }
    } else // second bin not full
    {
      second.add(key, value);
      if (first.nextNonEmpty != second) {
        second.nextNonEmpty = first.nextNonEmpty;
        first.nextNonEmpty = second;
      }
    }

  }

  private void sortUp() {

    // determine the first array big enough to take them all
    int cnt = 8; // value count of first 2 bins is always 8
    SortedBin tbin = second; // target bin
    SortedBin lastNonEmpty = second;
    do {
      tbin = tbin.next();
      int nentries = tbin.binSize - tbin.lp;
      if (nentries > 0) {
        cnt += nentries;
        lastNonEmpty = tbin;
      }
    }
    while (cnt > tbin.binSize);

    long[] al_t = tbin.al;
    Object[] vla_t = tbin.vla;
    int tp = tbin.binSize - cnt; // target pointer

    // unlink any higher, non-empty arrays
    SortedBin otherNonEmpty = lastNonEmpty.nextNonEmpty;
    lastNonEmpty.nextNonEmpty = null;

    // now merge the content of these non-empty bins into the target bin
    while (firstNonEmpty != null) {
      // copy current minimum to target array
      SortedBin minBin = firstNonEmpty.getMinBin();
      al_t[tp] = minBin.lv;
      vla_t[tp++] = minBin.dropLowest();
    }

    tp = tbin.binSize - cnt;
    tbin.lp = tp; // new target low pointer
    tbin.lv = tbin.al[tp];
    tbin.nextNonEmpty = otherNonEmpty;
    firstNonEmpty = tbin;
  }

  /** Removes all entries. */
  public void clear() {
    size = 0;
    first = new SortedBin(4, this);
    second = new SortedBin(4, this);
    firstNonEmpty = null;
  }

  /**
   * @return the number of entries currently in the heap
   */
  public int getSize() {
    return size;
  }
}
