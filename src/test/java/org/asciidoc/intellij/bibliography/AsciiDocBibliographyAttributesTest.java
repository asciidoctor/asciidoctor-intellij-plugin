package org.asciidoc.intellij.bibliography;

import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.asciidoc.intellij.inspections.AsciiDocBibliographyUnknownEntryInspection;

import java.util.List;

/**
 * AP6 in the editor: <code>bibliography-database</code> as an attribute of the page, also outside of Antora.
 * As in Asciidoctor, the <code>antora.yml</code> sets the attribute hard: the page can only override a value that ends
 * with <code>@</code>. An attribute entry applies from its position on.
 */
public class AsciiDocBibliographyAttributesTest extends AsciiDocBibliographyTestBase {

  @Override
  public void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(AsciiDocBibliographyUnknownEntryInspection.class);
  }

  public void testHeaderOverridesTheDefaultDatabaseInAntora() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n\ncite:[Cus<caret>tom2020]");
    AsciiDocBibliographyEntryElement target = resolveAtCaret();
    assertEquals("custom.bib", target.getVirtualFile().getName());
    assertEquals(CUSTOM_BIB.indexOf("Custom2020"), target.getTextOffset());
  }

  public void testHeaderDoesNotFallBackToTheDefaultDatabase() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n\ncite:[New<caret>ell1991]");
    assertUnresolved();
  }

  public void testDatabaseOfTheAntoraYamlWinsOverThePage() {
    // antora.yml sets the attribute hard, as Antora passes it to Asciidoctor
    component("./literatur.bib");
    myFixture.addFileToProject("other.bib", "@misc{Other2020,\n}\n");
    open("= Title\n:bibliography-database: other.bib\n\ncite:[Cus<caret>tom2020] cite:[Other2020]");
    assertEquals("literatur.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testPageOverridesASoftSetDatabaseOfTheAntoraYaml() {
    component("./literatur.bib@");
    myFixture.addFileToProject("other.bib", "@misc{Other2020,\n}\n");
    open("= Title\n:bibliography-database: other.bib\n\ncite:[Oth<caret>er2020]");
    assertEquals("other.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testSoftSetDatabaseOfTheAntoraYamlAppliesWithoutPageAttribute() {
    component("./literatur.bib@");
    open("cite:[Cus<caret>tom2020]");
    assertEquals("literatur.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testHeaderPathIsRelativeToTheComponentInAntora() {
    component(null);
    myFixture.addFileToProject("refs/custom.bib", CUSTOM_BIB);
    open(":bibliography-database: refs/custom.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("custom.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testHeaderValueIsNormalized() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: ./custom.bib@\n\ncite:[Cus<caret>tom2020]");
    assertEquals("custom.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testAttributeBeforeAndAfterTheTitleIsPartOfTheHeader() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n= Title\n:author: Someone\n\ncite:[Cus<caret>tom2020]");
    assertEquals("custom.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testAttributeInTheBodyAppliesFromItsPosition() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open("= Title\n\ntext\n\n:bibliography-database: custom.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("custom.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testAttributeAfterTheCitationDoesNotApply() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open("= Title\n\ncite:[Cus<caret>tom2020]\n\n:bibliography-database: custom.bib\n");
    assertUnresolved();
  }

  public void testUnsetAttributeFallsBackToTheDefault() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n\ntext\n\n:bibliography-database!:\n\ncite:[New<caret>ell1991]");
    assertEquals("bibliography.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testHeaderWithoutAntoraIsRelativeToThePage() {
    myFixture.addFileToProject("docs/sub/refs.bib", CUSTOM_BIB);
    openPlain("docs/sub", ":bibliography-database: refs.bib\n\ncite:[Cus<caret>tom2020]");
    AsciiDocBibliographyEntryElement target = resolveAtCaret();
    assertEquals("refs.bib", target.getVirtualFile().getName());
    assertEquals(CUSTOM_BIB.indexOf("Custom2020"), target.getTextOffset());
  }

  public void testHeaderWithoutAntoraCanReachAParentDirectory() {
    myFixture.addFileToProject("docs/refs.bib", CUSTOM_BIB);
    openPlain("docs/sub", ":bibliography-database: ../refs.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("refs.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testDocdirInTheHeaderWithoutAntora() {
    myFixture.addFileToProject("docs/sub/refs.bib", CUSTOM_BIB);
    openPlain("docs/sub", ":bibliography-database: {docdir}/refs.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("refs.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testDocdirInTheHeaderInAntora() {
    component(null);
    myFixture.addFileToProject("modules/ROOT/pages/refs.bib", CUSTOM_BIB);
    open(":bibliography-database: {docdir}/refs.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("refs.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testReferenceToAnotherAttributeOfTheHeader() {
    component(null);
    myFixture.addFileToProject("refs/custom.bib", CUSTOM_BIB);
    open(":bib-dir: refs\n:bibliography-database: {bib-dir}/custom.bib\n\ncite:[Cus<caret>tom2020]");
    assertEquals("custom.bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testDocnameInTheHeader() {
    openPlain("docs", ":bibliography-database: {docname}.bib\n\ncite:[Cus<caret>tom2020]");
    String docname = myFixture.getFile().getName().replaceFirst("\\.adoc$", "");
    myFixture.addFileToProject("docs/" + docname + ".bib", CUSTOM_BIB);
    assertEquals(docname + ".bib", resolveAtCaret().getVirtualFile().getName());
  }

  public void testUnknownReferenceDoesNotResolve() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: {unknown}/custom.bib\n\ncite:[Cus<caret>tom2020]");
    assertUnresolved();
  }

  public void testReferencesInTheAntoraYamlAreNotResolved() {
    myFixture.addFileToProject("antora.yml",
      "name: test\nversion: 1.0\nasciidoc:\n  attributes:\n    bibliography-database: \"{docdir}/custom.bib\"\n");
    myFixture.addFileToProject("modules/ROOT/pages/custom.bib", CUSTOM_BIB);
    open("cite:[Cus<caret>tom2020]");
    assertUnresolved();
  }

  public void testDocdirInAPartialWithAttributesSeparatedByBlankLines() {
    component(null);
    myFixture.addFileToProject("modules/ROOT/partials/methodik/t.bib", CUSTOM_BIB);
    PsiFile file = myFixture.addFileToProject("modules/ROOT/partials/methodik/chapter.adoc",
      ":translate: x\n\n:bibliography-database: {docdir}/t.bib\n// :bibliography-page: bibliography.adoc\n\n== Section\n\ncite:[Custom2020] cite:[Unknown2020]\n");
    myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
    myFixture.getEditor().getCaretModel().moveToOffset(file.getText().indexOf("Custom2020") + 3);
    assertEquals("t.bib", resolveAtCaret().getVirtualFile().getName());
    assertEquals(List.of("Unknown2020|Unknown bibliography entry 'Unknown2020'"), warnings());
  }

  public void testWithoutAntoraAndWithoutAttributeThereIsNoDefaultDatabase() {
    myFixture.addFileToProject("docs/sub/bibliography.bib", DEFAULT_BIB);
    openPlain("docs/sub", "cite:[New<caret>ell1991]");
    assertUnresolved();
  }

  public void testInspectionUsesTheHeaderWithoutAntora() {
    myFixture.addFileToProject("docs/refs.bib", CUSTOM_BIB);
    openPlain("docs", ":bibliography-database: refs.bib\n\ncite:[Custom2020] and cite:[Unknown2020]");
    assertEquals(List.of("Unknown2020|Unknown bibliography entry 'Unknown2020'"), warnings());
  }

  public void testInspectionUsesTheHeaderInAntora() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n\ncite:[Custom2020] and cite:[Newell1991]");
    assertEquals(List.of("Newell1991|Unknown bibliography entry 'Newell1991'"), warnings());
  }

  public void testCompletionUsesTheHeaderWithoutAntora() {
    myFixture.addFileToProject("docs/refs.bib", CUSTOM_BIB);
    openPlain("docs", ":bibliography-database: refs.bib\n\ncite:[<caret>]");
    assertEquals(List.of("Custom2020"), idsAtCaret());
    myFixture.completeBasic();
    List<String> lookup = myFixture.getLookupElementStrings();
    if (lookup == null) {
      // the only suggestion has been inserted
      myFixture.checkResult(":bibliography-database: refs.bib\n\ncite:[Custom2020<caret>]");
    } else {
      assertContainsElements(lookup, "Custom2020");
    }
  }

  public void testCompletionUsesTheHeaderInAntora() {
    component(null);
    myFixture.addFileToProject("custom.bib", CUSTOM_BIB);
    open(":bibliography-database: custom.bib\n\ncite:[<caret>]");
    assertEquals(List.of("Custom2020"), idsAtCaret());
  }

  private List<String> warnings() {
    return myFixture.doHighlighting().stream()
      .filter(info -> HighlightSeverity.WARNING.equals(info.getSeverity()))
      .filter(info -> info.getDescription() != null && info.getDescription().startsWith("Unknown bibliography entry"))
      .map(info -> info.getText() + "|" + info.getDescription())
      .toList();
  }

  private List<String> idsAtCaret() {
    PsiFile file = myFixture.getFile();
    int offset = myFixture.getCaretOffset();
    PsiElement position = file.findElementAt(offset);
    return AsciiDocBibliography.completionIds(position, offset, file).stream().map(BibTexEntry::id).toList();
  }
}
