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
package us.ihmc.jros2.parser;

import us.ihmc.jros2.parser.field.InterfaceField;
import us.ihmc.jros2.parser.util.InterfaceTools;

import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Representation of a ROS 2 interface. Possible implementations:
 * <ul>
 *   <li>ROS 2 msg (.msg)</li>
 *   <li>ROS 2 service (.srv)</li>
 *   <li>ROS 2 action (.action)</li>
 * </ul>
 */
public abstract class InterfaceContext
{
   private static final Set<String> JAVA_LANG_CLASSES = Set.of(
      "Boolean", "Byte", "Character", "Class", "ClassLoader", "ClassValue",
      "Compiler", "Double", "Enum", "Float", "InheritableThreadLocal",
      "Integer", "Long", "Math", "Number", "Object", "Package", "Process",
      "ProcessBuilder", "Runtime", "RuntimePermission", "SecurityManager",
      "Short", "StackTraceElement", "StrictMath", "String", "StringBuffer",
      "StringBuilder", "System", "Thread", "ThreadGroup", "ThreadLocal",
      "Throwable", "Void"
   );

   private final String schema;
   private final Map<String, InterfaceField> fields;

   private String packageResourceName;
   private String packageName;
   private String resourceName;
   private String headerComment;
   private String javaClassName;
   private String javaPackageName;
   private String typeHash;
   private String serviceTypeHash;
   private boolean serviceSection;
   private String extraImplements;

   protected InterfaceContext(String schema)
   {
      this.schema = schema;
      fields = new LinkedHashMap<>();
   }

   public String getSchema()
   {
      return schema;
   }

   public Map<String, InterfaceField> getFields()
   {
      return fields;
   }

   public List<InterfaceField> getFieldList()
   {
      return new LinkedList<>(fields.values());
   }

   public void setPackageResourceName(String packageResourceName)
   {
      this.packageResourceName = packageResourceName;

      String[] package0Resource1 = InterfaceTools.checkAndParsePackageResourceName(packageResourceName);
      packageName = package0Resource1[0];
      resourceName = package0Resource1[1];
      javaPackageName = packageName;
      javaClassName = resourceName.split("\\.")[0];

      // Append _ if the name conflicts with java.lang classes
      if (JAVA_LANG_CLASSES.contains(javaClassName))
      {
         System.out.println(javaClassName + " is a java.lang class, appending _ to class name");

         javaClassName = javaClassName + "_";
      }
   }

   public String getPackageResourceName()
   {
      return packageResourceName;
   }

   public String getPackageName()
   {
      return packageName;
   }

   public String getResourceName()
   {
      return resourceName;
   }

   public void setHeaderComment(String headerComment)
   {
      this.headerComment = headerComment;
   }

   public String getHeaderComment()
   {
      return headerComment;
   }

   public void setJavaClassName(String javaClassName)
   {
      this.javaClassName = javaClassName;
   }

   public String getJavaClassName()
   {
      return javaClassName;
   }

   public String getJavaPackageName()
   {
      return javaPackageName;
   }

   /**
    * @return the ROS 2 type name used in type descriptions, e.g. {@code std_msgs/msg/String} (without any Java-specific
    *       suffix such as the {@code _} appended to {@code String_})
    */
   public String getRosTypeName()
   {
      return packageName + "/msg/" + resourceName.split("\\.")[0];
   }

   /**
    * Resolves the ROS 2 type name ({@code pkg/msg/Type} or {@code pkg/action/Type}) of a nested non-builtin field
    * referenced from this interface.
    */
   public String resolveNestedRosTypeName(String fieldType)
   {
      int slash = fieldType.lastIndexOf('/');
      String typePackage = slash >= 0 ? fieldType.substring(0, slash) : packageName;
      return typePackage + "/msg/" + fieldType.substring(slash + 1);
   }

   /**
    * @return true if the interface has no fields other than constants. ROS 2 then adds the member
    *       {@code uint8 structure_needs_at_least_one_member}, which is serialized as one byte.
    */
   public boolean isEmptyStructure()
   {
      for (InterfaceField field : fields.values())
      {
         if (field.getConstantValue() == null)
         {
            return false;
         }
      }

      return true;
   }

   /**
    * @return true if the interface has a (non-array, non-constant) field {@code std_msgs/Header header}, the ROS
    *       convention for stamped messages. The generated class then implements {@code ROS2Message.WithHeader}, so that
    *       jros2 reads the header (publisher age statistics) through a plain interface call instead of reflection.
    */
   public boolean isWithHeader()
   {
      InterfaceField header = fields.get("header");
      return header != null && header.getConstantValue() == null && !header.isArray() && "std_msgs.Header".equals(header.getJavaType());
   }

   /**
    * @return the RIHS01 type description hash (e.g. {@code RIHS01_df66...}), or null if it has not been computed
    */
   public String getTypeHash()
   {
      return typeHash;
   }

   public void setTypeHash(String typeHash)
   {
      this.typeHash = typeHash;
   }

   /**
    * @return true if this message is the request or response of a ROS 2 service (or of an action's derived service)
    */
   public boolean isServiceSection()
   {
      return serviceSection;
   }

   public void setServiceSection(boolean serviceSection)
   {
      this.serviceSection = serviceSection;
   }

   /**
    * @return the RIHS01 type hash of the enclosing service ({@code pkg/srv/Srv} or {@code pkg/action/Act_SendGoal}), or null
    */
   public String getServiceTypeHash()
   {
      return serviceTypeHash;
   }

   public void setServiceTypeHash(String serviceTypeHash)
   {
      this.serviceTypeHash = serviceTypeHash;
   }

   /**
    * @return an optional additional interface (fully qualified) implemented by the generated class, or null
    */
   public String getExtraImplements()
   {
      return extraImplements;
   }

   public void setExtraImplements(String extraImplements)
   {
      this.extraImplements = extraImplements;
   }

   public String getDDSName()
   {
      String javaClassNameSanitized = javaClassName.replace("_", "");
      return packageName + "::msg::dds_::" + javaClassNameSanitized + "_";
   }

   @Override
   public String toString()
   {
      return "InterfaceMeta{" + "packageResourceName='" + packageResourceName + '\'' + ", packageName='" + packageName + '\'' + ", resourceName='"
             + resourceName + '\'' + ", headerComment='" + headerComment + '\'' + ", javaClassName='" + javaClassName + '\'' + ", javaPackageName='"
             + javaPackageName + '\'' + '}';
   }
}
