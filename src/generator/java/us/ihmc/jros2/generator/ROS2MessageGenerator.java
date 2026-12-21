/*
 *  Copyright 2025 Florida Institute for Human and Machine Cognition (IHMC)
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package us.ihmc.jros2.generator;

import org.stringtemplate.v4.AttributeRenderer;
import org.stringtemplate.v4.ST;
import org.stringtemplate.v4.STGroup;
import us.ihmc.jros2.parser.MsgContext;
import us.ihmc.jros2.parser.field.InterfaceField;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Java code generator from a ROS2 Message schema.
 */
public class ROS2MessageGenerator
{
   /**
    * Template format for text copied from the .msg file into Java comments (the schema and the comments), see
    * {@link #escapeForJavaComment(String)}.
    */
   static final String JAVA_COMMENT_FORMAT = "javaComment";

   /**
    * Generate a Java class string from a {@link MsgContext}
    *
    * @param context     the ROS Message in {@link MsgContext} form
    * @param typeToClass a mapping of ROS2 Message type to Java class name for custom written ROS2 Java Message classes.
    *                    Pass an empty Map if not required.
    * @return the generated Java code as a string
    */
   public static String generateJavaClassContents(MsgContext context, Map<String, String> typeToClass)
   {
      String template = null;
      try (InputStream stream = ROS2MessageGenerator.class.getClassLoader().getResourceAsStream("ROS2Message.st"))
      {
         if (stream != null)
         {
            template = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
         }
      }
      catch (IOException e)
      {
         throw new RuntimeException(e);
      }

      if (template == null)
      {
         return "";
      }

      for (InterfaceField field : context.getFields().values())
      {
         // Match "pkg/Type" keys against both "pkg/Type" and same-package "Type" references
         String type = field.getType();
         String qualifiedType = type.contains("/") ? type : context.getPackageName() + "/" + type;
         String mappedClass = typeToClass.containsKey(type) ? typeToClass.get(type) : typeToClass.get(qualifiedType);
         if (mappedClass != null)
         {
            field.javaType(mappedClass);
         }
      }

      STGroup group = new STGroup();
      group.registerRenderer(String.class, new CommentRenderer());
      ST st = new ST(group, template);
      st.add("context", context);
      return removeExtraBlankLines(st.render());
   }

   /**
    * Removes the blank lines the template leaves behind: the per-field sections of the template end with a line break, so
    * without this a method body ends with a blank line, and fields without output leave several in a row. Removes every
    * blank line before a closing brace and all but the first of consecutive blank lines. Comments are left as they are,
    * because they quote the .msg definition.
    *
    * @param source generated Java source
    * @return the source without these blank lines
    */
   static String removeExtraBlankLines(String source)
   {
      String lineSeparator = source.contains("\r\n") ? "\r\n" : "\n";
      String[] lines = source.split("\\R", -1);
      List<String> kept = new ArrayList<>(lines.length);
      boolean inComment = false;
      for (int i = 0; i < lines.length; ++i)
      {
         String line = lines[i];
         if (inComment)
         {
            inComment = !line.contains("*/");
         }
         else if (line.isBlank())
         {
            int next = i + 1;
            while (next < lines.length && lines[next].isBlank())
            {
               ++next;
            }
            boolean atEndOfFile = next == lines.length;
            boolean beforeClosingBrace = !atEndOfFile && lines[next].strip().equals("}");
            boolean afterBlankLine = !kept.isEmpty() && kept.get(kept.size() - 1).isEmpty();
            if (!atEndOfFile && (beforeClosingBrace || afterBlankLine))
            {
               continue;
            }
            line = "";
         }
         else
         {
            inComment = line.strip().startsWith("/*") && !line.contains("*/");
         }
         kept.add(line);
      }
      return String.join(lineSeparator, kept);
   }

   /**
    * Makes text safe to place in a Java comment.
    * <ul>
    *    <li>Escapes block-comment terminators ({@code *}{@code /} -> {@code * /}) so they cannot prematurely close
    *    Javadoc comments while leaving string defaults/constants untouched during parsing.</li>
    *    <li>Escapes odd-length runs of backslashes followed by {@code u} so javac does not interpret them as unicode
    *    escapes inside comments (e.g. {@code C:\\users} or a backslash followed by {@code u000a}).</li>
    * </ul>
    *
    * @param text the comment text
    * @return text safe for placement in a Java comment
    */
   static String escapeForJavaComment(String text)
   {
      boolean hasCommentClose = text.contains("*/");
      boolean hasBackslash = text.indexOf('\\') >= 0;
      if (!hasCommentClose && !hasBackslash)
      {
         return text;
      }

      String sanitized = hasCommentClose ? text.replace("*/", "* /") : text;
      if (!hasBackslash)
      {
         return sanitized;
      }

      StringBuilder escaped = new StringBuilder(sanitized.length() + 8);
      int i = 0;
      while (i < sanitized.length())
      {
         char c = sanitized.charAt(i);
         if (c != '\\')
         {
            escaped.append(c);
            ++i;
            continue;
         }

         int runStart = i;
         while (i < sanitized.length() && sanitized.charAt(i) == '\\')
         {
            ++i;
         }
         int runLength = i - runStart;
         escaped.append(sanitized, runStart, i);
         if (runLength % 2 == 1 && i < sanitized.length() && sanitized.charAt(i) == 'u')
         {
            escaped.append('\\');
         }
      }
      return escaped.toString();
   }

   /**
    * Renders strings unchanged, except with {@code format="javaComment"} (see {@link #escapeForJavaComment(String)}).
    */
   private static final class CommentRenderer implements AttributeRenderer<Object>
   {
      @Override
      public String toString(Object value, String formatString, Locale locale)
      {
         String text = String.valueOf(value);
         return JAVA_COMMENT_FORMAT.equals(formatString) ? escapeForJavaComment(text) : text;
      }
   }
}
