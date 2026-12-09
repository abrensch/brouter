// context for simple expression
// context means:
// - the local variables
// - the local variable names
// - the lookup-input variables

package btools.expressions;

import java.io.IOException;

public final class BExpressionContextWay extends BExpressionContext {
  private boolean decodeForbidden = true;

  private static String[] buildInVariables =
    {"costfactor", "turncost", "uphillcostfactor", "downhillcostfactor", "initialcost", "nodeaccessgranted", "initialclassifier", "priorityclassifier", "classifiermask", "maxspeed", "uphillcost", "downhillcost", "uphillcutoff", "downhillcutoff"};

  protected String[] getBuildInVariableNames() {
    return buildInVariables;
  }

  public float getCostfactor() {
    return getBuildInVariable(0);
  }

  public float getTurncost() {
    return getBuildInVariable(1);
  }

  public float getUphillCostfactor() {
    return getBuildInVariable(2);
  }

  public float getDownhillCostfactor() {
    return getBuildInVariable(3);
  }

  public float getInitialcost() {
    return getBuildInVariable(4);
  }

  public float getNodeAccessGranted() {
    return getBuildInVariable(5);
  }

  public float getInitialClassifier() {
    return getBuildInVariable(6);
  }

  public float getPriorityClassifier() {
    return getBuildInVariable(7);
  }

  public float getClassifierMask() {
    return getBuildInVariable(8);
  }

  public float getMaxspeed() {
    return getBuildInVariable(9);
  }

  public float getUphillcost() {
    return getBuildInVariable(10);
  }

  public float getDownhillcost() {
    return getBuildInVariable(11);
  }

  public float getUphillcutoff() {
    return getBuildInVariable(12);
  }

  public float getDownhillcutoff() {
    return getBuildInVariable(13);
  }

  public BExpressionContextWay(BExpressionMetaData meta) {
    super("way", meta);
  }

  /**
   * Create an Expression-Context for way context
   *
   * @param hashSize size of hashmap for result caching
   */
  public BExpressionContextWay(int hashSize, BExpressionMetaData meta) {
    super("way", hashSize, meta);
  }

  /**
   * Reduce the description to the used tag-values, check access and unify.
   *
   * @return the reduced and unified description, or null if not accessible
   */
  public byte[] validate(byte[] description) throws IOException {
    byte[] res = reduce(description);
    if (!isAccessible(res)) {
      return null;
    }
    return unify(res);
  }

  private boolean isAccessible(byte[] description) {
    evaluate(false, description);
    float minCostFactor = getCostfactor();
    if (minCostFactor >= 9999.f) {
      setInverseVars();
      float reverseCostFactor = getCostfactor();
      if (reverseCostFactor < minCostFactor) {
        minCostFactor = reverseCostFactor;
      }
    }
    return minCostFactor < 9999.f || (decodeForbidden && minCostFactor < 10000.f);
  }

  public void setDecodeForbidden(boolean decodeForbidden) {
    this.decodeForbidden = decodeForbidden;
  }
}
