#include "fastddsjava.h"

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <string>

#include <fastdds/dds/core/ReturnCode.hpp>

namespace
{
std::atomic<JavaVM*> g_jvm{nullptr};
jclass g_nativeCallbackClass = nullptr;
std::atomic<jmethodID> g_callbackCallMethod{nullptr};
std::mutex g_callbackMethodMutex;

/** Owns the JNI global reference of one Java callback. Destroyed on whichever thread drops the last reference. */
struct JniCallback
{
   jobject global_ref = nullptr;

   ~JniCallback()
   {
      JavaVM* jvm = g_jvm.load(std::memory_order_acquire);
      // While the process exits the JVM may be gone; calling into it could block this thread forever.
      if (jvm != nullptr && global_ref != nullptr && !fastddsjava_process_exiting())
      {
         JNIEnv* env = nullptr;
         jint status = jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
         if (status == JNI_OK && env != nullptr)
         {
            env->DeleteGlobalRef(global_ref);
         }
         else if (status == JNI_EDETACHED)
         {
            // A thread that never called Java (e.g. a native thread dropping the last reference): attach just long
            // enough to release the reference, then restore its detached state.
#if defined(__ANDROID__)
            if (jvm->AttachCurrentThread(&env, nullptr) == JNI_OK && env != nullptr)
#else
            if (jvm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) == JNI_OK && env != nullptr)
#endif
            {
               env->DeleteGlobalRef(global_ref);
               jvm->DetachCurrentThread();
            }
         }
         global_ref = nullptr;
      }
   }
};

#if !defined(_WIN32)
/**
 * Detaches a Fast-DDS thread that getEnv() attached to the JVM when that thread ends. C++ thread_local destructors run
 * at thread exit while the JVM still knows the thread (before the pthread key destructors of HotSpot and ART). Without
 * this, every deleted participant would leave its callback threads attached forever: HotSpot keeps their
 * java.lang.Thread and VM structures, and ART warns or aborts ("Native thread exited without calling
 * DetachCurrentThread"). Skipped while the process exits (see fastddsjava_process_exiting()).
 *
 * Not used on Windows, where thread_local destructors of a DLL run under the loader lock; there the threads stay attached
 * as before.
 */
struct AttachedThreadGuard
{
   bool attached = false;

   ~AttachedThreadGuard()
   {
      JavaVM* jvm = g_jvm.load(std::memory_order_acquire);
      if (attached && jvm != nullptr && !fastddsjava_process_exiting())
         jvm->DetachCurrentThread();
   }
};

thread_local AttachedThreadGuard t_attached_thread;
#endif

JNIEnv* getEnv()
{
   JNIEnv* env = nullptr;
   JavaVM* jvm = g_jvm.load(std::memory_order_acquire);

   if (jvm != nullptr)
   {
      jint status = jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
      if (status == JNI_EDETACHED)
      {
         // Attach as daemon and leave attached for the lifetime of the Fast-DDS thread (detached when it ends, see
         // AttachedThreadGuard). Detaching after every on_data_available made e2e latency ~2x worse than JavaCPP.
         JavaVMAttachArgs args;
         args.version = JNI_VERSION_1_6;
         args.name = const_cast<char*>("fastdds-callback");
         args.group = nullptr;
#if defined(__ANDROID__)
         if (jvm->AttachCurrentThreadAsDaemon(&env, &args) != JNI_OK)
#else
         if (jvm->AttachCurrentThreadAsDaemon(reinterpret_cast<void**>(&env), &args) != JNI_OK)
#endif
         {
            env = nullptr;
         }
#if !defined(_WIN32)
         else
         {
            t_attached_thread.attached = true;
         }
#endif
      }
      else if (status != JNI_OK)
      {
         env = nullptr;
      }
   }

   return env;
}

void invokeCallback(jobject global_ref)
{
   jmethodID callMethod = g_callbackCallMethod.load(std::memory_order_acquire);
   if (global_ref != nullptr && callMethod != nullptr)
   {
      JNIEnv* env = getEnv();
      if (env != nullptr)
      {
         env->CallVoidMethod(global_ref, callMethod);
         if (env->ExceptionCheck())
         {
            env->ExceptionDescribe();
         }
      }
   }

   // Intentionally do not DetachCurrentThread here. Fast-DDS reuses native threads; keeping
   // them attached avoids Attach/Detach on every sample.
}

std::string jstringToString(JNIEnv* env, jstring value)
{
   if (value == nullptr)
      return {};
   const char* chars = env->GetStringUTFChars(value, nullptr);
   std::string out = chars != nullptr ? chars : "";
   if (chars != nullptr)
      env->ReleaseStringUTFChars(value, chars);
   return out;
}

void fillGuid(JNIEnv* env, jbyteArray guidOut, const uint8_t* guid)
{
   if (guidOut == nullptr || env->GetArrayLength(guidOut) < 16)
      return;
   env->SetByteArrayRegion(guidOut, 0, 16, reinterpret_cast<const jbyte*>(guid));
}

/** True if [offset, offset + length) lies within [0, capacity). */
bool inRange(jlong offset, jlong length, jlong capacity)
{
   return offset >= 0 && length >= 0 && capacity >= 0 && offset <= capacity && length <= capacity - offset;
}

bool lookupCallbackMethod(JNIEnv* env)
{
   jclass local = env->FindClass("us/ihmc/fastddsjava/natives/fastddsjavaCallback");
   if (local == nullptr)
   {
      env->ExceptionClear();
      return false;
   }

   jclass global = static_cast<jclass>(env->NewGlobalRef(local));
   env->DeleteLocalRef(local);
   if (global == nullptr)
      return false;

   // Method IDs from the interface are valid for all implementing classes.
   jmethodID method = env->GetMethodID(global, "call", "()V");
   if (method == nullptr)
   {
      env->ExceptionClear();
      env->DeleteGlobalRef(global);
      return false;
   }

   g_nativeCallbackClass = global;
   g_callbackCallMethod.store(method, std::memory_order_release);
   return true;
}

bool ensureCallbackMethod(JNIEnv* env)
{
   if (g_callbackCallMethod.load(std::memory_order_acquire) != nullptr)
      return true;
   std::lock_guard<std::mutex> lock(g_callbackMethodMutex);
   return g_callbackCallMethod.load(std::memory_order_relaxed) != nullptr || lookupCallbackMethod(env);
}

std::function<void()> makeJavaCallback(JNIEnv* env, jobject callback)
{
   if (callback == nullptr)
      return nullptr;
   if (!ensureCallbackMethod(env))
      return nullptr;

   auto holder = std::make_shared<JniCallback>();
   holder->global_ref = env->NewGlobalRef(callback);
   if (holder->global_ref == nullptr)
      return nullptr;

   return [holder]() { invokeCallback(holder->global_ref); };
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*)
{
   g_jvm.store(vm, std::memory_order_release);

   // Resolve the callback method eagerly (with the class loader that loads this library); fall back to lazy lookup.
   JNIEnv* env = nullptr;
   if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK && env != nullptr)
   {
      std::lock_guard<std::mutex> lock(g_callbackMethodMutex);
      if (g_callbackCallMethod.load(std::memory_order_relaxed) == nullptr)
         lookupCallbackMethod(env);
   }

   return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL JNI_OnUnload(JavaVM*, void*)
{
   std::lock_guard<std::mutex> lock(g_callbackMethodMutex);
   JavaVM* jvm = g_jvm.load(std::memory_order_acquire);
   if (jvm != nullptr && g_nativeCallbackClass != nullptr)
   {
      JNIEnv* env = nullptr;
      if (jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK && env != nullptr)
         env->DeleteGlobalRef(g_nativeCallbackClass);
   }
   g_nativeCallbackClass = nullptr;
   g_callbackCallMethod.store(nullptr, std::memory_order_release);
   g_jvm.store(nullptr, std::memory_order_release);
}

#define JNIFASTDDS(name) Java_us_ihmc_fastddsjava_natives_fastddsjava_##name

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(nativeAbiVersion)(JNIEnv*, jclass)
{
   return static_cast<jint>(fastddsjava_abi_version());
}

extern "C" JNIEXPORT jboolean JNICALL JNIFASTDDS(nativeHasSecurity)(JNIEnv*, jclass)
{
   return fastddsjava_has_security() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(loadXmlProfilesString)(JNIEnv* env, jclass, jstring xml)
{
   return static_cast<jint>(fastddsjava_load_xml_profiles_string(jstringToString(env, xml)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createParticipant)(JNIEnv* env, jclass, jstring profileName)
{
   return reinterpret_cast<jlong>(fastddsjava_create_participant(jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deleteParticipant)(JNIEnv*, jclass, jlong participant)
{
   return static_cast<jint>(fastddsjava_delete_participant(reinterpret_cast<void*>(participant)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createPublisher)(JNIEnv* env, jclass, jlong participant, jstring profileName)
{
   return reinterpret_cast<jlong>(fastddsjava_create_publisher(reinterpret_cast<void*>(participant), jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deletePublisher)(JNIEnv*, jclass, jlong participant, jlong publisher)
{
   return static_cast<jint>(fastddsjava_delete_publisher(reinterpret_cast<void*>(participant), reinterpret_cast<void*>(publisher)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createSubscriber)(JNIEnv* env, jclass, jlong participant, jstring profileName)
{
   return reinterpret_cast<jlong>(fastddsjava_create_subscriber(reinterpret_cast<void*>(participant), jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deleteSubscriber)(JNIEnv*, jclass, jlong participant, jlong subscriber)
{
   return static_cast<jint>(fastddsjava_delete_subscriber(reinterpret_cast<void*>(participant), reinterpret_cast<void*>(subscriber)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createTopicDataWrapperType)(JNIEnv* env, jclass, jstring name, jshort encapsulation)
{
   return reinterpret_cast<jlong>(fastddsjava_create_topic_data_wrapper_type(jstringToString(env, name), static_cast<uint16_t>(encapsulation)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createTypesupport)(JNIEnv*, jclass, jlong type)
{
   return reinterpret_cast<jlong>(fastddsjava_create_typesupport(reinterpret_cast<fastddsjava_TopicDataWrapperType*>(type)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(registerType)(JNIEnv*, jclass, jlong participant, jlong typeSupport)
{
   return static_cast<jint>(fastddsjava_register_type(reinterpret_cast<void*>(participant),
                                                      reinterpret_cast<fastddsjava_TypeSupportHolder*>(typeSupport)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(unregisterType)(JNIEnv* env, jclass, jlong participant, jstring typeName)
{
   return static_cast<jint>(fastddsjava_unregister_type(reinterpret_cast<void*>(participant), jstringToString(env, typeName)));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(deleteTypesupport)(JNIEnv*, jclass, jlong typeSupport)
{
   fastddsjava_delete_typesupport(reinterpret_cast<fastddsjava_TypeSupportHolder*>(typeSupport));
}

extern "C" JNIEXPORT jstring JNICALL JNIFASTDDS(topicDataWrapperTypeGetName)(JNIEnv* env, jclass, jlong type)
{
   std::string name = fastddsjava_topic_data_wrapper_type_get_name(reinterpret_cast<fastddsjava_TopicDataWrapperType*>(type));
   return env->NewStringUTF(name.c_str());
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createData)(JNIEnv*, jclass, jlong type)
{
   return reinterpret_cast<jlong>(fastddsjava_topic_data_wrapper_type_create_data(reinterpret_cast<fastddsjava_TopicDataWrapperType*>(type)));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(deleteData)(JNIEnv*, jclass, jlong type, jlong data)
{
   fastddsjava_topic_data_wrapper_type_delete_data(reinterpret_cast<fastddsjava_TopicDataWrapperType*>(type),
                                                   reinterpret_cast<fastddsjava_TopicDataWrapper*>(data));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createTopic)(JNIEnv* env, jclass, jlong participant, jlong type, jstring topicName, jstring profileName)
{
   return reinterpret_cast<jlong>(fastddsjava_create_topic(reinterpret_cast<void*>(participant), reinterpret_cast<fastddsjava_TopicDataWrapperType*>(type),
                                                           jstringToString(env, topicName), jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deleteTopic)(JNIEnv*, jclass, jlong participant, jlong topic)
{
   return static_cast<jint>(fastddsjava_delete_topic(reinterpret_cast<void*>(participant), reinterpret_cast<void*>(topic)));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createDataWriter)(JNIEnv* env, jclass, jlong publisher, jlong topic, jstring profileName)
{
   return reinterpret_cast<jlong>(
         fastddsjava_create_datawriter(reinterpret_cast<void*>(publisher), reinterpret_cast<void*>(topic), jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deleteDataWriter)(JNIEnv*, jclass, jlong publisher, jlong writer)
{
   return static_cast<jint>(fastddsjava_delete_datawriter(reinterpret_cast<void*>(publisher), reinterpret_cast<void*>(writer)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataWriterWrite)(JNIEnv*, jclass, jlong writer, jlong data)
{
   return static_cast<jint>(fastddsjava_datawriter_write(reinterpret_cast<void*>(writer), reinterpret_cast<fastddsjava_TopicDataWrapper*>(data)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataWriterWriteBuffer)(JNIEnv* env, jclass, jlong writer, jobject src, jint length)
{
   if (writer == 0 || src == nullptr || length <= 0)
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);
   const auto* address = static_cast<const uint8_t*>(env->GetDirectBufferAddress(src));
   if (address == nullptr || !inRange(0, length, env->GetDirectBufferCapacity(src)))
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);
   // The buffer is only read during this call (DataWriter::write serializes synchronously).
   return static_cast<jint>(fastddsjava_datawriter_write_view(reinterpret_cast<void*>(writer), address, static_cast<uint32_t>(length)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataWriterWriteBufferWithParams)(JNIEnv* env, jclass, jlong writer, jobject src, jint length,
                                                                              jbyteArray relatedWriterGuid, jlong relatedSequenceNumber,
                                                                              jbyteArray sampleWriterGuidOut, jlongArray sampleSequenceNumberOut)
{
   if (writer == 0 || src == nullptr || length <= 0)
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);
   const auto* address = static_cast<const uint8_t*>(env->GetDirectBufferAddress(src));
   if (address == nullptr || !inRange(0, length, env->GetDirectBufferCapacity(src)))
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);

   uint8_t related_guid[16];
   const uint8_t* related_guid_ptr = nullptr;
   if (relatedWriterGuid != nullptr)
   {
      if (env->GetArrayLength(relatedWriterGuid) < 16)
         return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);
      env->GetByteArrayRegion(relatedWriterGuid, 0, 16, reinterpret_cast<jbyte*>(related_guid));
      related_guid_ptr = related_guid;
   }

   if (sampleWriterGuidOut != nullptr && env->GetArrayLength(sampleWriterGuidOut) < 16)
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);
   if (sampleSequenceNumberOut != nullptr && env->GetArrayLength(sampleSequenceNumberOut) < 1)
      return static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER);

   uint8_t sample_guid[16];
   int64_t sample_seq = -1;
   uint32_t ret = fastddsjava_datawriter_write_view_with_params(reinterpret_cast<void*>(writer), address, static_cast<uint32_t>(length),
                                                                related_guid_ptr, static_cast<int64_t>(relatedSequenceNumber),
                                                                sampleWriterGuidOut != nullptr ? sample_guid : nullptr,
                                                                sampleSequenceNumberOut != nullptr ? &sample_seq : nullptr);
   if (ret == eprosima::fastdds::dds::RETCODE_OK)
   {
      if (sampleWriterGuidOut != nullptr)
         fillGuid(env, sampleWriterGuidOut, sample_guid);
      if (sampleSequenceNumberOut != nullptr)
      {
         jlong seq = static_cast<jlong>(sample_seq);
         env->SetLongArrayRegion(sampleSequenceNumberOut, 0, 1, &seq);
      }
   }
   return static_cast<jint>(ret);
}

extern "C" JNIEXPORT jboolean JNICALL JNIFASTDDS(dataWriterIsMatchedWith)(JNIEnv* env, jclass, jlong writer, jbyteArray readerGuid)
{
   if (writer == 0 || readerGuid == nullptr || env->GetArrayLength(readerGuid) < 16)
      return JNI_FALSE;
   uint8_t guid[16];
   env->GetByteArrayRegion(readerGuid, 0, 16, reinterpret_cast<jbyte*>(guid));
   return fastddsjava_datawriter_is_matched_with(reinterpret_cast<void*>(writer), guid) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataWriterSetListener)(JNIEnv*, jclass, jlong writer, jlong listener)
{
   return static_cast<jint>(fastddsjava_datawriter_set_listener(reinterpret_cast<void*>(writer),
                                                                reinterpret_cast<fastddsjava_DataWriterListener*>(listener)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataWriterGetPublicationMatchedCount)(JNIEnv*, jclass, jlong writer)
{
   eprosima::fastdds::dds::PublicationMatchedStatus status;
   if (fastddsjava_datawriter_get_publication_matched_status(reinterpret_cast<void*>(writer), status) != 0)
      return 0;
   return static_cast<jint>(status.current_count);
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createDataReader)(JNIEnv* env, jclass, jlong subscriber, jlong topic, jlong listener, jstring profileName)
{
   return reinterpret_cast<jlong>(fastddsjava_create_datareader(reinterpret_cast<void*>(subscriber), reinterpret_cast<void*>(topic),
                                                                reinterpret_cast<fastddsjava_DataReaderListener*>(listener),
                                                                jstringToString(env, profileName)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(deleteDataReader)(JNIEnv*, jclass, jlong subscriber, jlong reader)
{
   return static_cast<jint>(fastddsjava_delete_datareader(reinterpret_cast<void*>(subscriber), reinterpret_cast<void*>(reader)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderReadNextSample)(JNIEnv*, jclass, jlong reader, jlong data, jlong sampleInfo)
{
   return static_cast<jint>(fastddsjava_datareader_read_next_sample(reinterpret_cast<void*>(reader), reinterpret_cast<void*>(data),
                                                                    reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderTakeNextCustom)(JNIEnv*, jclass, jlong reader, jlong data, jlong sampleInfo)
{
   return static_cast<jint>(fastddsjava_datareader_take_next_custom(reinterpret_cast<void*>(reader), reinterpret_cast<void*>(data),
                                                                   reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderTakeNextToBuffer)(JNIEnv* env, jclass, jlong reader, jlong data, jlong sampleInfo,
                                                                         jobject dst, jint dstCapacity)
{
   if (dstCapacity < 0)
      return -(FASTDDSJAVA_TAKE_ERROR_BASE + static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER));
   uint8_t* address = nullptr;
   uint32_t capacity = 0;
   if (dst != nullptr && dstCapacity > 0)
   {
      // The caller learns where the payload is from the result alone (result <= dstCapacity: in dst), so dst must be a
      // direct buffer that really provides dstCapacity bytes. Otherwise nothing is taken.
      address = static_cast<uint8_t*>(env->GetDirectBufferAddress(dst));
      if (address == nullptr || env->GetDirectBufferCapacity(dst) < static_cast<jlong>(dstCapacity))
         return -(FASTDDSJAVA_TAKE_ERROR_BASE + static_cast<jint>(eprosima::fastdds::dds::RETCODE_BAD_PARAMETER));
      capacity = static_cast<uint32_t>(dstCapacity);
   }
   return static_cast<jint>(fastddsjava_datareader_take_next_to_buffer(reinterpret_cast<void*>(reader),
                                                                       reinterpret_cast<fastddsjava_TopicDataWrapper*>(data),
                                                                       reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo),
                                                                       address, capacity));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderSetListener)(JNIEnv*, jclass, jlong reader, jlong listener)
{
   return static_cast<jint>(fastddsjava_datareader_set_listener(reinterpret_cast<void*>(reader),
                                                                reinterpret_cast<fastddsjava_DataReaderListener*>(listener)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderGetUnreadCount)(JNIEnv*, jclass, jlong reader)
{
   return static_cast<jint>(fastddsjava_datareader_get_unread_count(reinterpret_cast<void*>(reader)));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderGetSubscriptionMatchedCount)(JNIEnv*, jclass, jlong reader)
{
   eprosima::fastdds::dds::SubscriptionMatchedStatus status;
   if (fastddsjava_datareader_get_subscription_matched_status(reinterpret_cast<void*>(reader), status) != 0)
      return 0;
   return static_cast<jint>(status.current_count);
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(dataReaderGetSubscriptionMatchedStatus)(JNIEnv* env, jclass, jlong reader, jbyteArray lastPublicationGuidOut)
{
   eprosima::fastdds::dds::SubscriptionMatchedStatus status;
   if (fastddsjava_datareader_get_subscription_matched_status(reinterpret_cast<void*>(reader), status) != 0)
      return 0;
   uint8_t guid[16];
   fastddsjava_subscription_matched_status_last_publication_guid(status, guid);
   fillGuid(env, lastPublicationGuidOut, guid);
   return static_cast<jint>(status.current_count);
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(getParticipantGuid)(JNIEnv* env, jclass, jlong participant, jbyteArray guidOut)
{
   uint8_t guid[16];
   fastddsjava_get_participant_guid(reinterpret_cast<void*>(participant), guid);
   fillGuid(env, guidOut, guid);
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(getWriterGuid)(JNIEnv* env, jclass, jlong writer, jbyteArray guidOut)
{
   uint8_t guid[16];
   fastddsjava_get_writer_guid(reinterpret_cast<void*>(writer), guid);
   fillGuid(env, guidOut, guid);
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(getReaderGuid)(JNIEnv* env, jclass, jlong reader, jbyteArray guidOut)
{
   uint8_t guid[16];
   fastddsjava_get_reader_guid(reinterpret_cast<void*>(reader), guid);
   fillGuid(env, guidOut, guid);
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(topicDataResize)(JNIEnv*, jclass, jlong data, jint size)
{
   if (size < 0)
      return;
   fastddsjava_topic_data_resize(reinterpret_cast<fastddsjava_TopicDataWrapper*>(data), static_cast<size_t>(size));
}

extern "C" JNIEXPORT jint JNICALL JNIFASTDDS(topicDataSize)(JNIEnv*, jclass, jlong data)
{
   return static_cast<jint>(fastddsjava_topic_data_size(reinterpret_cast<fastddsjava_TopicDataWrapper*>(data)));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(topicDataWrite)(JNIEnv* env, jclass, jlong data, jbyteArray src, jint offset, jint length)
{
   if (data == 0 || src == nullptr || length <= 0 || !inRange(offset, length, env->GetArrayLength(src)))
      return;
   auto* wrapper = reinterpret_cast<fastddsjava_TopicDataWrapper*>(data);
   size_t required = static_cast<size_t>(length);
   if (wrapper->data_vector.size() < required)
      wrapper->data_vector.resize(required);
   env->GetByteArrayRegion(src, offset, length, reinterpret_cast<jbyte*>(wrapper->data_vector.data()));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(topicDataRead)(JNIEnv* env, jclass, jlong data, jbyteArray dst, jint offset, jint length)
{
   if (data == 0 || dst == nullptr || length <= 0 || !inRange(offset, length, env->GetArrayLength(dst)))
      return;
   auto* wrapper = reinterpret_cast<fastddsjava_TopicDataWrapper*>(data);
   size_t n = std::min(static_cast<size_t>(length), wrapper->data_vector.size());
   if (n > 0)
      env->SetByteArrayRegion(dst, offset, static_cast<jsize>(n), reinterpret_cast<const jbyte*>(wrapper->data_vector.data()));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(topicDataWriteBuffer)(JNIEnv* env, jclass, jlong data, jobject src, jint offset, jint length)
{
   if (data == 0 || src == nullptr || length <= 0)
      return;
   void* address = env->GetDirectBufferAddress(src);
   if (address == nullptr || !inRange(offset, length, env->GetDirectBufferCapacity(src)))
      return;
   fastddsjava_topic_data_write(reinterpret_cast<fastddsjava_TopicDataWrapper*>(data),
                                static_cast<const uint8_t*>(address) + offset,
                                static_cast<size_t>(length));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(topicDataReadBuffer)(JNIEnv* env, jclass, jlong data, jobject dst, jint offset, jint length)
{
   if (data == 0 || dst == nullptr || length <= 0)
      return;
   void* address = env->GetDirectBufferAddress(dst);
   if (address == nullptr || !inRange(offset, length, env->GetDirectBufferCapacity(dst)))
      return;
   fastddsjava_topic_data_read(reinterpret_cast<fastddsjava_TopicDataWrapper*>(data),
                               static_cast<uint8_t*>(address) + offset,
                               static_cast<size_t>(length));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createSampleInfo)(JNIEnv*, jclass)
{
   return reinterpret_cast<jlong>(fastddsjava_create_sample_info());
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(deleteSampleInfo)(JNIEnv*, jclass, jlong sampleInfo)
{
   fastddsjava_delete_sample_info(reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo));
}

extern "C" JNIEXPORT jboolean JNICALL JNIFASTDDS(sampleInfoValidData)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr && info->valid_data ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(sampleInfoSourceTimestampNanos)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr ? static_cast<jlong>(info->source_timestamp.to_ns()) : 0;
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(sampleInfoReceptionTimestampNanos)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr ? static_cast<jlong>(info->reception_timestamp.to_ns()) : 0;
}

extern "C" JNIEXPORT jshort JNICALL JNIFASTDDS(sampleInfoSampleState)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr ? static_cast<jshort>(info->sample_state) : 0;
}

extern "C" JNIEXPORT jshort JNICALL JNIFASTDDS(sampleInfoViewState)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr ? static_cast<jshort>(info->view_state) : 0;
}

extern "C" JNIEXPORT jshort JNICALL JNIFASTDDS(sampleInfoInstanceState)(JNIEnv*, jclass, jlong sampleInfo)
{
   auto* info = reinterpret_cast<eprosima::fastdds::dds::SampleInfo*>(sampleInfo);
   return info != nullptr ? static_cast<jshort>(info->instance_state) : 0;
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(sampleInfoSampleIdentity)(JNIEnv* env, jclass, jlong sampleInfo, jbyteArray writerGuidOut)
{
   uint8_t guid[16];
   int64_t seq = fastddsjava_sample_info_sample_identity(reinterpret_cast<const eprosima::fastdds::dds::SampleInfo*>(sampleInfo), guid);
   fillGuid(env, writerGuidOut, guid);
   return static_cast<jlong>(seq);
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(sampleInfoRelatedSampleIdentity)(JNIEnv* env, jclass, jlong sampleInfo, jbyteArray writerGuidOut)
{
   uint8_t guid[16];
   int64_t seq = fastddsjava_sample_info_related_sample_identity(reinterpret_cast<const eprosima::fastdds::dds::SampleInfo*>(sampleInfo), guid);
   fillGuid(env, writerGuidOut, guid);
   return static_cast<jlong>(seq);
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createDataReaderListener)(JNIEnv*, jclass)
{
   return reinterpret_cast<jlong>(fastddsjava_create_datareader_listener());
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(deleteDataReaderListener)(JNIEnv*, jclass, jlong listener)
{
   fastddsjava_delete_datareader_listener(reinterpret_cast<fastddsjava_DataReaderListener*>(listener));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(dataReaderListenerSetOnDataAvailable)(JNIEnv* env, jclass, jlong listener, jobject callback)
{
   auto* nativeListener = reinterpret_cast<fastddsjava_DataReaderListener*>(listener);
   if (nativeListener != nullptr)
      fastddsjava_datareader_listener_set_on_data_available(nativeListener, makeJavaCallback(env, callback));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(dataReaderListenerSetOnSubscriptionMatched)(JNIEnv* env, jclass, jlong listener, jobject callback)
{
   auto* nativeListener = reinterpret_cast<fastddsjava_DataReaderListener*>(listener);
   if (nativeListener != nullptr)
      fastddsjava_datareader_listener_set_on_subscription_matched(nativeListener, makeJavaCallback(env, callback));
}

extern "C" JNIEXPORT jlong JNICALL JNIFASTDDS(createDataWriterListener)(JNIEnv*, jclass)
{
   return reinterpret_cast<jlong>(fastddsjava_create_datawriter_listener());
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(deleteDataWriterListener)(JNIEnv*, jclass, jlong listener)
{
   fastddsjava_delete_datawriter_listener(reinterpret_cast<fastddsjava_DataWriterListener*>(listener));
}

extern "C" JNIEXPORT void JNICALL JNIFASTDDS(dataWriterListenerSetOnPublicationMatched)(JNIEnv* env, jclass, jlong listener, jobject callback)
{
   auto* nativeListener = reinterpret_cast<fastddsjava_DataWriterListener*>(listener);
   if (nativeListener != nullptr)
      fastddsjava_datawriter_listener_set_on_publication_matched(nativeListener, makeJavaCallback(env, callback));
}
