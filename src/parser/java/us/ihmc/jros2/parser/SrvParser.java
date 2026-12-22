/*
 *  Copyright 2026 Florida Institute for Human and Machine Cognition (IHMC)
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
package us.ihmc.jros2.parser;

import us.ihmc.jros2.parser.field.InterfaceFieldParsingException;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * Parses ROS 2 service (.srv) definitions into a {@link SrvContext}.
 */
public final class SrvParser
{
   public static final String SECTION_SEPARATOR = "---";

   private SrvParser()
   {
   }

   /**
    * Parses a ROS 2 service (.srv) schema whose request and response sections are separated by a single {@code ---} line.
    *
    * @param schema              contents of the .srv file
    * @param packageResourceName e.g. {@code example_interfaces/AddTwoInts.srv}
    * @return the parsed service context
    * @throws IllegalArgumentException       if the schema does not contain exactly one {@code ---} separator
    * @throws InterfaceFieldParsingException if any field cannot be parsed
    */
   public static SrvContext parseSrv(String schema, String packageResourceName) throws InterfaceFieldParsingException
   {
      List<String> sections = splitSections(schema, 2, packageResourceName);
      SrvSectionContext request = parseSection(sections.get(0), packageResourceName, SrvSectionContext.REQUEST_SUFFIX);
      SrvSectionContext response = parseSection(sections.get(1), packageResourceName, SrvSectionContext.RESPONSE_SUFFIX);
      return new SrvContext(schema, request, response);
   }

   static List<String> splitSections(String schema, int expectedSections, String packageResourceName)
   {
      List<StringJoiner> sections = new ArrayList<>();
      sections.add(new StringJoiner("\n"));

      for (String line : schema.split("\\R", -1))
      {
         if (line.trim().equals(SECTION_SEPARATOR))
         {
            sections.add(new StringJoiner("\n"));
            continue;
         }
         sections.get(sections.size() - 1).add(line);
      }

      if (sections.size() != expectedSections)
      {
         int expectedSeparators = expectedSections - 1;
         throw new IllegalArgumentException(packageResourceName + " must contain exactly " + expectedSeparators + " '" + SECTION_SEPARATOR + "' separator"
                                            + (expectedSeparators == 1 ? "" : "s") + ", found " + (sections.size() - 1));
      }

      List<String> result = new ArrayList<>(expectedSections);
      for (StringJoiner section : sections)
      {
         result.add(section.toString());
      }
      return result;
   }

   private static SrvSectionContext parseSection(String section, String packageResourceName, String suffix) throws InterfaceFieldParsingException
   {
      SrvSectionContext context = new SrvSectionContext(section, packageResourceName, suffix);
      MsgParser.parseFields(context, section);
      return context;
   }
}
