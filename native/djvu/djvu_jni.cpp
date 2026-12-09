#include <jni.h>
#include "ddjvuapi.h"
#include "miniexp.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <thread>
#include <vector>

namespace {
struct Book {
    ddjvu_context_t* context = ddjvu_context_create("KRASIMIRA");
    ddjvu_document_t* document = nullptr;
    ~Book() {
        if (document) ddjvu_document_release(document);
        if (context) ddjvu_context_release(context);
    }
};
Book* book(jlong address) { return reinterpret_cast<Book*>(address); }

void error(JNIEnv* env, const char* text) {
    auto type = env->FindClass("java/io/IOException");
    if (type) env->ThrowNew(type, text);
}
void drain(Book* b) {
    while (ddjvu_message_peek(b->context)) ddjvu_message_pop(b->context);
}
template <typename Condition> bool wait(Book* b, Condition done) {
    auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(25);
    do {
        drain(b);
        if (done()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(8));
    } while (std::chrono::steady_clock::now() < deadline);
    return false;
}
void append_text(miniexp_t value, std::string& output, int depth) {
    if (depth > 20 || output.size() > 5'000'000) return;
    if (miniexp_stringp(value)) {
        const auto* text = miniexp_to_str(value);
        if (!output.empty() && output.back() != '\n' && output.back() != ' ') output.push_back(' ');
        output += text;
        return;
    }
    if (!miniexp_consp(value)) return;
    auto first = miniexp_car(value);
    const auto* kind = miniexp_symbolp(first) ? miniexp_to_name(first) : nullptr;
    for (auto list = miniexp_cdr(value); miniexp_consp(list); list = miniexp_cdr(list)) {
        append_text(miniexp_car(list), output, depth + 1);
    }
    if (kind && (!std::strcmp(kind, "line") || !std::strcmp(kind, "para"))
        && !output.empty() && output.back() != '\n') output.push_back('\n');
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_bg_krasimira_reader_DjvuNative_open(JNIEnv* env, jobject, jbyteArray filename) {
    const auto length = env->GetArrayLength(filename);
    if (length <= 0 || length > 16'384) { error(env, "Invalid DJVU path"); return 0; }
    std::string path(length, '\0');
    env->GetByteArrayRegion(filename, 0, length, reinterpret_cast<jbyte*>(path.data()));
    auto current = std::make_unique<Book>();
    if (!current->context) { error(env, "Cannot initialize DjVuLibre"); return 0; }
    current->document = ddjvu_document_create_by_filename_utf8(current->context, path.c_str(), false);
    if (!current->document || !wait(current.get(), [&] { return ddjvu_document_decoding_done(current->document); })
        || ddjvu_document_decoding_error(current->document)) {
        error(env, "Cannot open DJVU");
        return 0;
    }
    return reinterpret_cast<jlong>(current.release());
}

extern "C" JNIEXPORT void JNICALL
Java_bg_krasimira_reader_DjvuNative_close(JNIEnv*, jobject, jlong address) { delete book(address); }

extern "C" JNIEXPORT jint JNICALL
Java_bg_krasimira_reader_DjvuNative_pageCount(JNIEnv*, jobject, jlong address) {
    return ddjvu_document_get_pagenum(book(address)->document);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_bg_krasimira_reader_DjvuNative_text(JNIEnv* env, jobject, jlong address, jint index) {
    auto* current = book(address);
    miniexp_t expression = miniexp_dummy;
    if (!wait(current,[&] {
        expression = ddjvu_document_get_pagetext(current->document, index, "word");
        return expression != miniexp_dummy;
    })) {
        error(env, "DJVU text extraction timed out");
        return nullptr;
    }
    std::string text;
    append_text(expression, text, 0);
    if (expression != miniexp_nil) ddjvu_miniexp_release(current->document, expression);
    auto result = env->NewByteArray(text.size());
    if (result && !text.empty()) env->SetByteArrayRegion(result, 0, text.size(),
        reinterpret_cast<const jbyte*>(text.data()));
    return result;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_bg_krasimira_reader_DjvuNative_render(JNIEnv* env, jobject, jlong address, jint index) {
    auto* current = book(address);
    auto release = [](ddjvu_page_t* p) { ddjvu_page_release(p); };
    std::unique_ptr<ddjvu_page_t, decltype(release)> page(ddjvu_page_create_by_pageno(current->document, index), release);
    if (!page || !wait(current, [&] { return ddjvu_page_decoding_done(page.get()); })
        || ddjvu_page_decoding_error(page.get())) {
        error(env, "Cannot decode DJVU page");
        return nullptr;
    }
    const auto original_width = ddjvu_page_get_width(page.get());
    const auto original_height = ddjvu_page_get_height(page.get());
    if (original_width <= 0 || original_height <= 0) { error(env, "Invalid DJVU page bounds"); return nullptr; }
    const auto max_scale = std::sqrt(12'000'000.0 / (static_cast<double>(original_width) * original_height));
    const auto dpi = std::max(1, ddjvu_page_get_resolution(page.get()));
    const auto scale = std::min(max_scale, 300.0 / dpi);
    const auto width = static_cast<unsigned>(std::max(1.0, std::floor(scale * original_width)));
    const auto height = static_cast<unsigned>(std::max(1.0, std::floor(scale * original_height)));
    if (static_cast<uint64_t>(width) * height > 12'000'000) { error(env, "DJVU page is too large"); return nullptr; }
    ddjvu_rect_t bounds{0, 0, width, height};
    std::unique_ptr<ddjvu_format_t, decltype(&ddjvu_format_release)> format(
        ddjvu_format_create(DDJVU_FORMAT_RGB24, 0, nullptr), ddjvu_format_release);
    if (!format) { error(env, "Cannot initialize DJVU renderer"); return nullptr; }
    ddjvu_format_set_y_direction(format.get(), 1);
    ddjvu_format_set_row_order(format.get(), 1);
    const auto count = width * height;
    std::vector<uint8_t> rgb(count * 3);
    if (!ddjvu_page_render(page.get(), DDJVU_RENDER_COLOR, &bounds, &bounds, format.get(),
        width * 3, reinterpret_cast<char*>(rgb.data()))) {
        error(env, "DJVU rendering failed");
        return nullptr;
    }
    std::vector<jint> pixels(count + 2);
    pixels[0] = width;
    pixels[1] = height;
    for (unsigned i = 0; i < count; ++i) {
        pixels[i+2] = static_cast<jint>(0xff000000u | (rgb[3*i] << 16) | (rgb[3*i+1] << 8) | rgb[3*i+2]);
    }
    auto output = env->NewIntArray(pixels.size());
    if (output) env->SetIntArrayRegion(output, 0, pixels.size(), pixels.data());
    return output;
}
