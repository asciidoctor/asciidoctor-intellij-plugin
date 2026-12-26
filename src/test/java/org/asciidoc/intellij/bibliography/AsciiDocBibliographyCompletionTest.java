package org.asciidoc.intellij.bibliography;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;

import java.util.List;

/**
 * AP5: The editor completes the identifier in a <code>cite:</code> macro from the bibliography.
 * <p>
 * Positions without a suggestion are checked with {@link AsciiDocBibliography#completionIds}. An empty
 * completion shows a "no suggestions" hint, and that hint fails in the test environment of the IDE
 * (a jsoup version conflict in the IDE's HTML pane), independent of this plugin.
 */
public class AsciiDocBibliographyCompletionTest extends AsciiDocBibliographyTestBase {

  public void testSuggestsAllIds() {
    component(null);
    assertContainsElements(complete("cite:[<caret>]"), "Newell1991", "Newell1992", "Aa2017");
  }

  public void testSuggestsIdsForAPrefix() {
    component(null);
    List<String> result = complete("cite:[Newell<caret>]");
    assertContainsElements(result, "Newell1991", "Newell1992");
    assertDoesntContain(result, "Aa2017");
  }

  public void testInsertsTheIdIfItIsTheOnlyMatch() {
    component(null);
    open("cite:[Aa<caret>]");
    myFixture.completeBasic();
    myFixture.checkResult("cite:[Aa2017<caret>]");
  }

  public void testSuggestsIdsForTheFirstAttributeOfAMacroWithText() {
    component(null);
    assertContainsElements(complete("Text cite:[<caret>, page=42] text"), "Newell1991", "Aa2017");
  }

  public void testNoIdsInOtherMacros() {
    component(null);
    assertDoesntContain(complete("image::a.png[<caret>]"), "Newell1991", "Aa2017");
    open("kbd:[<caret>]");
    assertEmpty(idsAtCaret());
  }

  public void testNoIdsAfterTheFirstAttribute() {
    component(null);
    open("cite:[Newell1991, <caret>]");
    assertEmpty(idsAtCaret());
    open("cite:[Newell1991, page=<caret>]");
    assertEmpty(idsAtCaret());
  }

  public void testNoIdsOutsideOfTheBrackets() {
    component(null);
    open("cite:<caret>[Newell1991]");
    assertEmpty(idsAtCaret());
    open("cite:[Newell1991]<caret>");
    assertEmpty(idsAtCaret());
  }

  public void testUsesTheDatabaseFromTheAntoraYaml() {
    component("./literatur.bib");
    List<String> result = complete("cite:[<caret>]");
    assertContainsElements(result, "Custom2020");
    assertDoesntContain(result, "Newell1991", "Aa2017");
  }

  public void testNoIdsWithoutABibliographyFile() {
    myFixture.addFileToProject("antora.yml", "name: test\nversion: 1.0\n");
    open("cite:[<caret>]");
    assertEmpty(idsAtCaret());
  }

  public void testNoIdsOutsideOfAntora() {
    myFixture.addFileToProject("bibliography.bib", DEFAULT_BIB);
    myFixture.configureByText("test.adoc", "cite:[<caret>]");
    assertEmpty(idsAtCaret());
  }

  private List<String> complete(String textWithCaret) {
    open(textWithCaret);
    myFixture.completeBasic();
    List<String> strings = myFixture.getLookupElementStrings();
    return strings == null ? List.of() : strings;
  }

  private List<String> idsAtCaret() {
    PsiFile file = myFixture.getFile();
    int offset = myFixture.getCaretOffset();
    PsiElement position = file.findElementAt(offset);
    return AsciiDocBibliography.completionIds(position, offset, file).stream().map(BibTexEntry::id).toList();
  }
}
