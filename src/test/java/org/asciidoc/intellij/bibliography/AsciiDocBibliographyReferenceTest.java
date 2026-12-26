package org.asciidoc.intellij.bibliography;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;

/**
 * AP4: Ctrl+click on the identifier of a <code>cite:</code> macro navigates to the entry in the bibliography.
 */
public class AsciiDocBibliographyReferenceTest extends AsciiDocBibliographyTestBase {

  public void testResolvesToTheEntryInTheDefaultDatabase() {
    component(null);
    open("cite:[Newell<caret>1991]");
    AsciiDocBibliographyEntryElement target = resolveAtCaret();
    assertEquals("bibliography.bib", target.getVirtualFile().getName());
    assertEquals("Newell1991", target.getEntryId());
    assertEquals(DEFAULT_BIB.indexOf("Newell1991"), target.getTextOffset());
  }

  public void testResolvesTheSecondEntry() {
    component(null);
    open("Text cite:[A<caret>a2017] text");
    AsciiDocBibliographyEntryElement target = resolveAtCaret();
    assertEquals("Aa2017", target.getEntryId());
    assertEquals(DEFAULT_BIB.indexOf("Aa2017"), target.getTextOffset());
  }

  public void testResolvesWithLocator() {
    component(null);
    open("cite:[Newell<caret>1991, page=42]");
    assertEquals("Newell1991", resolveAtCaret().getEntryId());
  }

  public void testReferenceCoversOnlyTheIdentifier() {
    component(null);
    open("cite:[ New<caret>ell1991 , page=42]");
    PsiReference reference = referenceAtCaret();
    assertEquals("Newell1991", reference.getRangeInElement().substring(reference.getElement().getText()));
  }

  public void testNoReferenceOnTheLocator() {
    component(null);
    open("cite:[Newell1991, pa<caret>ge=42]");
    assertNull(myFixture.getFile().findReferenceAt(myFixture.getCaretOffset()));
  }

  public void testUsesTheDatabaseFromTheAntoraYaml() {
    component("./literatur.bib");
    open("cite:[Cus<caret>tom2020]");
    AsciiDocBibliographyEntryElement target = resolveAtCaret();
    assertEquals("literatur.bib", target.getVirtualFile().getName());
    assertEquals(CUSTOM_BIB.indexOf("Custom2020"), target.getTextOffset());
  }

  public void testDoesNotFallBackToTheDefaultFileIfADatabaseIsConfigured() {
    component("./literatur.bib");
    open("cite:[New<caret>ell1991]");
    assertUnresolved();
  }

  public void testUnknownIdDoesNotResolve() {
    component(null);
    open("cite:[Unk<caret>nown2020]");
    assertUnresolved();
  }

  public void testMissingBibliographyFileDoesNotResolve() {
    myFixture.addFileToProject("antora.yml", "name: test\nversion: 1.0\n");
    open("cite:[New<caret>ell1991]");
    assertUnresolved();
  }

  public void testOutsideOfAntoraDoesNotResolve() {
    myFixture.addFileToProject("bibliography.bib", DEFAULT_BIB);
    myFixture.configureByText("test.adoc", "cite:[New<caret>ell1991]");
    assertUnresolved();
  }

  public void testSecondGroupIsNotSupported() {
    component(null);
    open("cite:[Newell1991]+[A<caret>a2017]");
    assertNull(myFixture.getFile().findReferenceAt(myFixture.getCaretOffset()));
  }

  public void testOtherMacrosHaveNoBibliographyReference() {
    component(null);
    open("kbd:[New<caret>ell1991]");
    assertNull(myFixture.getFile().findReferenceAt(myFixture.getCaretOffset()));
  }

  private PsiReference referenceAtCaret() {
    PsiReference reference = myFixture.getFile().findReferenceAt(myFixture.getCaretOffset());
    assertNotNull("no reference at the caret", reference);
    return reference;
  }

  private AsciiDocBibliographyEntryElement resolveAtCaret() {
    PsiElement target = referenceAtCaret().resolve();
    assertInstanceOf(target, AsciiDocBibliographyEntryElement.class);
    return (AsciiDocBibliographyEntryElement) target;
  }

  private void assertUnresolved() {
    PsiReference reference = myFixture.getFile().findReferenceAt(myFixture.getCaretOffset());
    if (reference != null) {
      assertNull(reference.resolve());
    }
  }
}
