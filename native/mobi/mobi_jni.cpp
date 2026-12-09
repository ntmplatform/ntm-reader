#include <jni.h>
#include "mobi.h"
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

namespace {
void error(JNIEnv* env, const char* text) {
    auto type = env->FindClass("java/io/IOException");
    if (type) env->ThrowNew(type, text);
}
jbyteArray bytes(JNIEnv* env, const unsigned char* text, size_t size) {
    auto result = env->NewByteArray(size);
    if (result && size) env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte*>(text));
    return result;
}
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_bg_krasimira_reader_MobiNative_extract(JNIEnv* env, jobject, jbyteArray filename) {
    auto size = env->GetArrayLength(filename);
    if (size <= 0 || size > 16'384) { error(env, "Invalid MOBI path"); return nullptr; }
    std::string path(size, '\0');
    env->GetByteArrayRegion(filename, 0, size, reinterpret_cast<jbyte*>(path.data()));
    std::unique_ptr<MOBIData, decltype(&mobi_free)> data(mobi_init(), mobi_free);
    if (!data || mobi_load_filename(data.get(), path.c_str()) != MOBI_SUCCESS || mobi_is_encrypted(data.get())) {
        error(env, "Cannot open a DRM-free MOBI document");
        return nullptr;
    }
    std::unique_ptr<MOBIRawml, decltype(&mobi_free_rawml)> raw(mobi_init_rawml(data.get()), mobi_free_rawml);
    if (!raw || mobi_parse_rawml_opt(raw.get(), data.get(), false, false, true) != MOBI_SUCCESS) {
        error(env, "Cannot reconstruct Kindle markup");
        return nullptr;
    }
    std::vector<const MOBIPart*> parts;
    size_t total = 0;
    for (auto part = raw->markup; part; part = part->next) {
        if (part->type != T_HTML || !part->data || part->size == 0) continue;
        if (part->size > 64'000'000 - total || parts.size() >= 10'000) {
            error(env, "Kindle markup is too large");
            return nullptr;
        }
        total += part->size;
        parts.push_back(part);
    }
    auto type = env->FindClass("[B");
    auto result = env->NewObjectArray(parts.size() + 2, type, nullptr);
    if (!result) return nullptr;
    auto put = [&](int index, const unsigned char* text, size_t count) {
        auto value = bytes(env, text, count);
        if (!value) return false;
        env->SetObjectArrayElement(result, index, value);
        env->DeleteLocalRef(value);
        return !env->ExceptionCheck();
    };
    std::unique_ptr<char, decltype(&free)> title(mobi_meta_get_title(data.get()), free);
    std::unique_ptr<char, decltype(&free)> author(mobi_meta_get_author(data.get()), free);
    if (!put(0, reinterpret_cast<unsigned char*>(title.get()), title ? std::strlen(title.get()) : 0)) return nullptr;
    if (!put(1, reinterpret_cast<unsigned char*>(author.get()), author ? std::strlen(author.get()) : 0)) return nullptr;
    for (size_t i = 0; i < parts.size(); ++i) {
        if (!put(i + 2, parts[i]->data, parts[i]->size)) return nullptr;
    }
    return result;
}
