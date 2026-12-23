package org.asciidoc.intellij.psi;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import org.asciidoc.intellij.inspections.AsciiDocVisitor;
import org.asciidoc.intellij.lexer.AsciiDocTokenTypes;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public class AsciiDocListing extends AbstractAsciiDocCodeBlock {
  AsciiDocListing(IElementType type) {
    super(type);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof AsciiDocVisitor asciiDocVisitor) {
      asciiDocVisitor.visitBlocks(this);
      return;
    }

    super.accept(visitor);
  }

  @Override
  public TextRange getContentTextRange() {
    return getContentTextRange(AsciiDocTokenTypes.LISTING_BLOCK_DELIMITER, AsciiDocTokenTypes.LITERAL_BLOCK_DELIMITER);
  }

  @Override
  public boolean validateContent() {
    for (AsciiDocBlockAttributes blockAttributes : PsiTreeUtil.getChildrenOfTypeAsList(this, AsciiDocBlockAttributes.class)) {
      String[] attr = blockAttributes.getAttributes();
      if (attr != null && attr.length > 0 && attr[0].contains("%novalidate")) {
        return false;
      }
      String opts = blockAttributes.getAttribute("opts");
      if (opts != null) {
        for (String opt : opts.split(",", -1)) {
          if (opt.trim().equals("novalidate")) {
            return false;
          }
        }
      }
    }
    return true;
  }

  @Override
  public String getFenceLanguage() {
    List<AsciiDocBlockAttributes> lines = PsiTreeUtil.getChildrenOfTypeAsList(this, AsciiDocBlockAttributes.class);
    if (!lines.isEmpty()) {
      String[] positional = new String[2];
      String namedLanguage = null;
      for (AsciiDocBlockAttributes line : lines) {
        PsiElement first = line.getFirstChild().getNextSibling();
        if (first instanceof AsciiDocAttributeReference) {
          String[] resolved = line.getAttributes();
          if (resolved != null) {
            System.arraycopy(resolved, 0, positional, 0, Math.min(resolved.length, positional.length));
          }
          continue;
        }
        int slot = 0;
        boolean occupied = false;
        boolean hasSeparator = false;
        for (PsiElement child = line.getFirstChild(); child != null; child = child.getNextSibling()) {
          if (child instanceof AsciiDocAttributeInBrackets attribute) {
            String name = attribute.getAttrName();
            if (attribute.getNode().findChildByType(AsciiDocTokenTypes.ASSIGNMENT) != null) {
              if ("language".equals(name)) {
                namedLanguage = attribute.getAttrValue();
              }
            } else if (name != null && !name.startsWith(".") && !name.startsWith("%") && slot < positional.length) {
              positional[slot] = name;
            }
            occupied = true;
          } else if (child.getNode().getElementType() == AsciiDocTokenTypes.SEPARATOR && ",".equals(child.getText())) {
            if (!occupied && slot < positional.length) {
              positional[slot] = "";
            }
            slot++;
            occupied = false;
            hasSeparator = true;
          }
        }
        if (hasSeparator && !occupied && slot < positional.length) {
          positional[slot] = "";
        }
      }
      String style = positional[0];
      if (style != null) {
        int locationOfPercent = style.indexOf('%');
        if (locationOfPercent != -1) {
          style = style.substring(0, locationOfPercent);
        }
      }
      String language = positional[1] != null ? positional[1] : namedLanguage;
      if (style != null && ("source".equalsIgnoreCase(style) || style.isEmpty()) && language != null && !language.isEmpty()) {
        return "source-" + language;
      } else if ("plantuml".equalsIgnoreCase(style)) {
        return "diagram-plantuml";
      } else if ("salt".equalsIgnoreCase(style)) {
        return "diagram-salt";
      } else if ("graphviz".equalsIgnoreCase(style)) {
        return "diagram-graphviz";
      }
    }

    // check for markdown style listing
    PsiElement child = this.getFirstChild();
    if (child != null && child.getNode() != null && child.getNode().getElementType() == AsciiDocTokenTypes.LISTING_BLOCK_DELIMITER &&
        child.getText().startsWith("`")) {
      child = child.getNextSibling();
      if (child != null && child.getNode() != null && child.getNode().getElementType() == AsciiDocTokenTypes.LISTING_TEXT) {
        return "source-" + child.getText();
      }
    }
    return null;
  }

  public static class Manipulator extends AbstractManipulator<AsciiDocListing> {

    @Override
    protected AsciiDocListing createElement(AsciiDocListing element, String content) {
      return AsciiDocPsiElementFactory.createListing(element.getProject(), content);
    }
  }

}
