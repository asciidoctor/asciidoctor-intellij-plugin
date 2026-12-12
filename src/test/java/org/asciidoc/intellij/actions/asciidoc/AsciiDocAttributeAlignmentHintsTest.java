package org.asciidoc.intellij.actions.asciidoc;

import com.intellij.codeInsight.daemon.impl.InlayHintsPassFactoryInternal;
import com.intellij.codeInsight.hints.InlayHintsSettings;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Inlay;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.asciidoc.intellij.AsciiDocLanguage;

import java.util.List;

public class AsciiDocAttributeAlignmentHintsTest extends BasePlatformTestCase {
  private final AsciiDocAttributeAlignmentHints provider = new AsciiDocAttributeAlignmentHints();

  public void testAlignmentAndLiveUpdates() {
    String text = ":a: value\n:longer: value\n\n:x: value\n:medium: value\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.doHighlighting();
    assertEquals(2, inlays().size());
    assertAligned(text.indexOf("value"), text.indexOf("value", text.indexOf("value") + 1));
    assertEquals(text, myFixture.getEditor().getDocument().getText());

    WriteCommandAction.runWriteCommandAction(getProject(), () ->
      myFixture.getEditor().getDocument().replaceString(1, 2, "longer"));
    PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
    myFixture.doHighlighting();
    assertEquals(1, inlays().size());
    assertEquals(":longer: value\n:longer: value\n\n:x: value\n:medium: value\n",
      myFixture.getEditor().getDocument().getText());

    var settings = InlayHintsSettings.instance();
    try {
      settings.changeHintTypeStatus(provider.getKey(), AsciiDocLanguage.INSTANCE, false);
      InlayHintsPassFactoryInternal.Companion.restartDaemonUpdatingHints(getProject());
      myFixture.doHighlighting();
      assertTrue(inlays().isEmpty());
    } finally {
      settings.changeHintTypeStatus(provider.getKey(), AsciiDocLanguage.INSTANCE, true);
    }
  }

  public void testUnsupportedDeclarationsBreakGroups() {
    String text = """
      :a: value
      :very-long!:
      :b: value

      :c: value
      :multiline: first \\
      second
      :d: value

      ----
      :not-an-attribute: value
      :nor-this: value
      ----
      """;
    myFixture.configureByText("test.adoc", text);
    myFixture.doHighlighting();
    assertTrue(inlays().isEmpty());
    assertEquals(text, myFixture.getEditor().getDocument().getText());
  }

  public void testDifferentExistingSpaces() {
    String text = ":a:   value\n:longer: value\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.doHighlighting();
    assertEquals(1, inlays().size());
    assertAligned(text.indexOf("value"), text.lastIndexOf("value"));
    assertEquals(text, myFixture.getEditor().getDocument().getText());
  }

  public void testHeaderAttributesWithSoftWraps() {
    String text = "= Title\n:author: value\n:revision-date: value\n\nText.\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.getEditor().getSettings().setUseSoftWraps(true);
    myFixture.doHighlighting();
    assertEquals(1, inlays().size());
    assertAligned(text.indexOf("value"), text.lastIndexOf("value"));
  }

  public void testTooWideWithSoftWraps() {
    String text = ":a: a long value\n:longer-name: a long value\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.getEditor().getSettings().setUseSoftWraps(true);
    myFixture.getEditor().getContentComponent().setSize(80, 300);
    myFixture.doHighlighting();
    assertTrue(inlays().isEmpty());
  }

  private void assertAligned(int first, int second) {
    var editor = myFixture.getEditor();
    assertEquals(editor.offsetToXY(first + 1).x, editor.offsetToXY(second + 1).x);
  }

  private List<Inlay<?>> inlays() {
    var editor = myFixture.getEditor();
    return editor.getInlayModel().getInlineElementsInRange(0, editor.getDocument().getTextLength());
  }
}
