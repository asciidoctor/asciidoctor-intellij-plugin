package org.asciidoc.intellij.actions;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public class ConvertToAsciiDocFileTest extends BasePlatformTestCase {

  public void testKeepsMarkdownAlongsideConvertedFile() {
    String markdown = "# Title\n\nSome *text*.\n";
    PsiFile source = myFixture.addFileToProject("docs/guide.md", markdown);
    myFixture.configureFromExistingVirtualFile(source.getVirtualFile());

    myFixture.performEditorAction("asciidoc.convert.document");

    assertTrue(source.isValid());
    assertEquals("guide.md", source.getName());
    assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(source.getVirtualFile()));
    assertEquals(markdown, source.getText());
    PsiFile converted = source.getContainingDirectory().findFile("guide.adoc");
    assertNotNull(converted);
    assertTrue(converted.getText().startsWith("= Title"));
  }
}
