package org.asciidoc.intellij.actions.asciidoc;

import com.intellij.codeInsight.daemon.impl.InlayHintsPassFactoryInternal;
import com.intellij.codeInsight.hints.CollectorWithSettings;
import com.intellij.codeInsight.hints.InlayHintsProviderExtension;
import com.intellij.codeInsight.hints.InlayHintsSinkImpl;
import com.intellij.codeInsight.hints.InlayHintsSettings;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.testFramework.EditorTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import org.asciidoc.intellij.AsciiDocLanguage;

import java.util.List;

public class AsciiDocTableAlignmentHintsTest extends BasePlatformTestCase {
  private final AsciiDocTableAlignmentHints provider = new AsciiDocTableAlignmentHints();

  public void testAlignmentAndRefresh() {
    String text = "|===\n|a |b\n|longer |c\n|===\n";
    var settings = InlayHintsSettings.instance();
    var key = provider.getKey();
    try {
      myFixture.configureByText("test.adoc", text);
      assertTrue(InlayHintsProviderExtension.INSTANCE.findProviders().stream()
        .anyMatch(info -> info.getProvider() instanceof AsciiDocTableAlignmentHints));
      assertTrue(InlayHintsProviderExtension.INSTANCE.getInlayProviderName().getExtensionList().stream()
        .anyMatch(bean -> key.getId().equals(bean.getSettingsKeyId()) && bean.isEnabledByDefault()));
      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, false);
      assertFalse(settings.hintsShouldBeShown(key, AsciiDocLanguage.INSTANCE));
      assertTrue(inlays().isEmpty());

      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, true);
      assertTrue(settings.hintsShouldBeShown(key, AsciiDocLanguage.INSTANCE));
      runHints();
      assertEquals(1, inlays().size());
      assertEquals(text.indexOf("|b"), inlays().get(0).getOffset());
      assertEquals(myFixture.getEditor().offsetToXY(text.indexOf("|b") + 1).x,
        myFixture.getEditor().offsetToXY(text.indexOf("|c") + 1).x);
      assertEquals(text, myFixture.getEditor().getDocument().getText());

      WriteCommandAction.runWriteCommandAction(getProject(), () ->
        myFixture.getEditor().getDocument().replaceString(text.indexOf("longer"), text.indexOf("longer") + 6, "a"));
      com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
      runHints();
      assertTrue(inlays().isEmpty());

      WriteCommandAction.runWriteCommandAction(getProject(), () ->
        myFixture.getEditor().getDocument().replaceString(text.indexOf("longer"), text.indexOf("longer") + 1, "longer"));
      com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
      runHints();
      assertEquals(1, inlays().size());
      WriteCommandAction.runWriteCommandAction(getProject(), () ->
        myFixture.getEditor().getDocument().insertString(text.indexOf("longer") + 2, "\n"));
      com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
      runHints();
      assertTrue(inlays().isEmpty());

      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, false);
      assertFalse(settings.hintsShouldBeShown(key, AsciiDocLanguage.INSTANCE));
    } finally {
      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, true);
    }
  }

  public void testUnsupportedTables() {
    var settings = InlayHintsSettings.instance();
    settings.changeHintTypeStatus(provider.getKey(), AsciiDocLanguage.INSTANCE, true);
    try {
      for (String text : List.of(
        "[cols=\"1,1\"]\n|===\n|a\n|b\n|longer |c\n|===\n",
        "|===\n|a |b\n2+|longer\n|===\n",
        "|===\n|a |b\n|longer |c\ninclude::other.adoc[]\n|===\n",
        "|===\n|a\t|b\n|longer |c\n|===\n",
        "|===\n|a |b\n |longer |c\n|===\n")) {
        myFixture.configureByText("test.adoc", text);
        runHints();
        assertTrue(text, inlays().isEmpty());
      }
    } finally {
      settings.changeHintTypeStatus(provider.getKey(), AsciiDocLanguage.INSTANCE, true);
    }
  }

  public void testThreeColumns() {
    String text = "|===\n|Name |Role |Location\n|Jo |Developer |Berlin\n|Alexandra |Designer |Rome\n|===\n";
    myFixture.configureByText("test.adoc", text);
    runHints();
    var editor = myFixture.getEditor();
    assertEquals(editor.offsetToXY(text.indexOf("|Role") + 1).x, editor.offsetToXY(text.indexOf("|Developer") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|Role") + 1).x, editor.offsetToXY(text.indexOf("|Designer") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|Location") + 1).x, editor.offsetToXY(text.indexOf("|Berlin") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|Location") + 1).x, editor.offsetToXY(text.indexOf("|Rome") + 1).x);
    assertEquals(text, editor.getDocument().getText());
  }

  public void testFormattedCells() {
    String text = "|===\n|*Bold* |one\n|_longer text_ |two\n|`code` |three\n|link:target[text] |four\n|===\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.doHighlighting();
    var editor = myFixture.getEditor();
    assertEquals(editor.offsetToXY(text.indexOf("|one") + 1).x, editor.offsetToXY(text.indexOf("|two") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|one") + 1).x, editor.offsetToXY(text.indexOf("|three") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|one") + 1).x, editor.offsetToXY(text.indexOf("|four") + 1).x);
    assertEquals(text, editor.getDocument().getText());
  }

  public void testSampleFirstTable() {
    String text = """
      = Visual table alignment

      The separators in these simple tables should align visually without adding spaces to this file.
      Edit a cell to see the padding update.

      |===
      |Name |Role |Location
      |Jo |Developer |Berlin
      |Alexandra |Designer |Rome
      |Sam |Technical writer |London
      |===

      [cols="1,1"]
      |===
      |Short |One
      |A longer entry |Two
      |===

      These examples include multiline rows, cell spans, and formatting:

      [cols="1,1"]
      |===
      |First
      |Second

      |Longer text |Third
      |===

      |===
      |One |Two
      2+|A cell spanning both columns
      |===

      |===
      |Plain |Text
      |*Formatted text* |Other
      |===
      """;
    myFixture.configureByText("test.adoc", text);
    myFixture.getEditor().getSettings().setUseSoftWraps(true);
    InlayHintsSettings.instance().changeHintTypeStatus(provider.getKey(), AsciiDocLanguage.INSTANCE, true);
    myFixture.doHighlighting();
    assertFalse(inlays().isEmpty());
    var editor = myFixture.getEditor();
    assertEquals(editor.offsetToXY(text.indexOf("|Role") + 1).x, editor.offsetToXY(text.indexOf("|Developer") + 1).x);
    assertEquals(editor.offsetToXY(text.indexOf("|Location") + 1).x, editor.offsetToXY(text.indexOf("|London") + 1).x);
  }

  public void testShortRowsWithSoftWrapsEnabled() {
    String text = "|===\n|a |b\n|longer |c\n|===\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.getEditor().getSettings().setUseSoftWraps(true);
    assertTrue(myFixture.getEditor().getSoftWrapModel().isSoftWrappingEnabled());
    runHints();
    assertEquals(1, inlays().size());
  }

  public void testRowsTooWideForSoftWraps() {
    String text = "|===\n|a |b\n|a much longer value |c\n|===\n";
    myFixture.configureByText("test.adoc", text);
    myFixture.getEditor().getSettings().setUseSoftWraps(true);
    myFixture.getEditor().getContentComponent().setSize(80, 300);
    runHints();
    assertEquals(AsciiDocTableAlignmentHints.supportsUnwrappedTables() ? 1 : 0, inlays().size());
  }

  public void testTableRowsDoNotWrapWhenAlignmentEnabled() {
    String text = """
      This ordinary paragraph with | is long enough to wrap normally in a narrow editor.

      |===
      |Short |A value that is long enough to wrap in a narrow editor
      |A longer entry |Other
      |===

      ----
      |This listing is long enough to wrap normally in a narrow editor.
      ----
      """;
    var settings = InlayHintsSettings.instance();
    var key = provider.getKey();
    try {
      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, true);
      myFixture.configureByText("test.adoc", text);
      var editor = myFixture.getEditor();
      EditorTestUtil.configureSoftWraps(editor, 160, 10);
      myFixture.doHighlighting();
      assertFalse(editor.getSoftWrapModel().getSoftWrapsForLine(0).isEmpty());
      assertTrue(editor.getSoftWrapModel().getSoftWrapsForLine(3).isEmpty());
      assertFalse(editor.getSoftWrapModel().getSoftWrapsForLine(8).isEmpty());
      assertFalse(inlays().isEmpty());
      assertEquals(editor.offsetToXY(text.indexOf("|A value") + 1).x,
        editor.offsetToXY(text.indexOf("|Other") + 1).x);
      assertTrue(((EditorEx) editor).getContentSize().width > editor.getScrollingModel().getVisibleArea().width);
      assertEquals(text, editor.getDocument().getText());

      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, false);
      UIUtil.dispatchAllInvocationEvents();
      assertFalse(editor.getSoftWrapModel().getSoftWrapsForLine(3).isEmpty());
      assertFalse(editor.getSoftWrapModel().getSoftWrapsForLine(0).isEmpty());
      InlayHintsPassFactoryInternal.Companion.restartDaemonUpdatingHints(getProject());
      myFixture.doHighlighting();
      assertTrue(inlays().isEmpty());

      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, true);
      UIUtil.dispatchAllInvocationEvents();
      assertTrue(editor.getSoftWrapModel().getSoftWrapsForLine(3).isEmpty());
      InlayHintsPassFactoryInternal.Companion.restartDaemonUpdatingHints(getProject());
      myFixture.doHighlighting();
      assertFalse(inlays().isEmpty());
      assertEquals(text, editor.getDocument().getText());
    } finally {
      settings.changeHintTypeStatus(key, AsciiDocLanguage.INSTANCE, true);
    }
  }

  private void runHints() {
    var editor = myFixture.getEditor();
    var file = myFixture.getFile();
    var sink = new InlayHintsSinkImpl(editor);
    var collector = provider.getCollectorFor(file, editor, provider.createSettings(), sink);
    assertNotNull(collector);
    new CollectorWithSettings<>(collector, provider.getKey(), AsciiDocLanguage.INSTANCE, sink)
      .collectTraversingAndApply(editor, file, true);
  }

  private List<Inlay<?>> inlays() {
    var editor = myFixture.getEditor();
    return editor.getInlayModel().getInlineElementsInRange(0, editor.getDocument().getTextLength());
  }
}
