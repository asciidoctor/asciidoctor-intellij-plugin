package org.asciidoc.intellij.inspections;

import org.asciidoc.intellij.quickfix.AsciiDocConvertPassthrough;

public class AsciiDocPassthroughInspectionTest extends AsciiDocQuickFixTestBase {

  private static final String NAME = new AsciiDocConvertPassthrough().getName();

  @Override
  public void setUp() throws Exception {
    super.setUp();
    //noinspection unchecked
    myFixture.enableInspections(AsciiDocPassthroughInspection.class);
  }

  public void testPassthroughV1() {
    doTest(NAME, true);
  }
  public void testPassthroughV2() {
    doTest(NAME, true);
  }
  public void testPassthroughV3() {
    doTest(NAME, true);
  }
  public void testPassthroughV4() {
    doTest(NAME, true);
  }

  public void testConversionPreservesSurroundingSentenceSpaces() {
    String paragraph = "First sentence. Second sentence.\n\n";
    String option = "Use `$$option$$`. For example:\n";
    myFixture.configureByText("test.adoc", paragraph + option.replace("$$option", "$$<caret>option"));
    myFixture.doHighlighting();
    applySingleQuickFix(NAME);
    assertEquals(paragraph + option.replace("$$", "++"), myFixture.getEditor().getDocument().getText());
  }

  @Override
  protected String getBasePath() {
    return "inspections/passthrough";
  }
}
