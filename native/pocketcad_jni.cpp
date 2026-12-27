// Thin JNI layer over Manifold's C API. One call per operation; no C++ exception leaves this file.
#include <jni.h>

#include <exception>
#include <memory>
#include <vector>

#include "manifold/manifoldc.h"

namespace {

template <typename T, void (*Delete)(T*)>
struct Deleter {
  void operator()(T* p) const { Delete(p); }
};
using Solid = std::unique_ptr<ManifoldManifold, Deleter<ManifoldManifold, manifold_delete_manifold>>;
using Mesh = std::unique_ptr<ManifoldMeshGL64, Deleter<ManifoldMeshGL64, manifold_delete_meshgl64>>;
using Vec =
    std::unique_ptr<ManifoldManifoldVec, Deleter<ManifoldManifoldVec, manifold_delete_manifold_vec>>;

void fail(JNIEnv* env, const char* message) {
  if (env->ExceptionCheck()) return;
  jclass cls = env->FindClass("bar/verdantbloom/pocketcad/core/KernelException");
  if (cls) env->ThrowNew(cls, message);
}

template <typename R, typename F>
R guarded(JNIEnv* env, F body) {
  try {
    return body();
  } catch (const std::exception& e) {
    fail(env, e.what());
  } catch (...) {
    fail(env, "unknown native error");
  }
  return R{};
}

ManifoldManifold* solid(jlong handle) { return reinterpret_cast<ManifoldManifold*>(handle); }

// Reading the status also forces Manifold's lazy evaluation, so errors surface here.
jlong release(JNIEnv* env, Solid s) {
  const ManifoldError status = manifold_status(s.get());
  if (status != MANIFOLD_NO_ERROR) {
    fail(env, manifold_error_string(status));
    return 0;
  }
  return reinterpret_cast<jlong>(s.release());
}

}  // namespace

#define JNI(ret, name) \
  extern "C" JNIEXPORT ret JNICALL Java_bar_verdantbloom_pocketcad_kernel_ManifoldNative_##name

JNI(jlong, fromMesh)(JNIEnv* env, jclass, jdoubleArray positions, jintArray triangles) {
  return guarded<jlong>(env, [&]() -> jlong {
    const jsize np = env->GetArrayLength(positions);
    const jsize nt = env->GetArrayLength(triangles);
    if (nt == 0) return release(env, Solid(manifold_empty()));
    std::vector<double> verts(np);
    std::vector<jint> ints(nt);
    env->GetDoubleArrayRegion(positions, 0, np, verts.data());
    env->GetIntArrayRegion(triangles, 0, nt, ints.data());
    std::vector<uint64_t> tris(ints.begin(), ints.end());
    Mesh mesh(manifold_meshgl64(verts.data(), np / 3, 3, tris.data(), nt / 3));
    return release(env, Solid(manifold_of_meshgl64(mesh.get())));
  });
}

// op: 0 union, 1 first minus the rest, 2 intersection (the order of ManifoldOpType).
JNI(jlong, combine)(JNIEnv* env, jclass, jint op, jlongArray handles) {
  return guarded<jlong>(env, [&]() -> jlong {
    if (op < 0 || op > 2) {
      fail(env, "unknown boolean operation");
      return 0;
    }
    const jsize n = env->GetArrayLength(handles);
    std::vector<jlong> hs(n);
    env->GetLongArrayRegion(handles, 0, n, hs.data());
    Vec vec(manifold_manifold_empty_vec());
    for (jlong h : hs) manifold_manifold_vec_push_back(vec.get(), solid(h));
    static constexpr ManifoldOpType ops[] = {MANIFOLD_ADD, MANIFOLD_SUBTRACT, MANIFOLD_INTERSECT};
    return release(env, Solid(manifold_batch_boolean(vec.get(), ops[op])));
  });
}

// Returns { double[] positions, int[] triangles } with every shared vertex stored once.
JNI(jobjectArray, toMesh)(JNIEnv* env, jclass, jlong handle) {
  return guarded<jobjectArray>(env, [&]() -> jobjectArray {
    Mesh mesh(manifold_get_meshgl64(solid(handle)));
    const size_t props = manifold_meshgl64_num_prop(mesh.get());
    const size_t nv = manifold_meshgl64_num_vert(mesh.get());
    const size_t nt = manifold_meshgl64_num_tri(mesh.get());
    if (nv > INT32_MAX / 3 || nt > INT32_MAX / 3) {
      fail(env, "result is too large");
      return nullptr;
    }

    // Vertices that differ only in properties are merged back to one index.
    std::vector<uint64_t> target(nv);
    for (size_t i = 0; i < nv; ++i) target[i] = i;
    const size_t merges = manifold_meshgl64_merge_length(mesh.get());
    const uint64_t* from = manifold_meshgl64_merge_from_vert(mesh.get());
    const uint64_t* to = manifold_meshgl64_merge_to_vert(mesh.get());
    for (size_t i = 0; i < merges; ++i) target[from[i]] = to[i];

    const double* src = manifold_meshgl64_vert_properties(mesh.get());
    const uint64_t* tri = manifold_meshgl64_tri_verts(mesh.get());
    std::vector<jint> index(nv, -1);
    std::vector<double> verts;
    std::vector<jint> tris(nt * 3);
    verts.reserve(nv * 3);
    for (size_t i = 0; i < nt * 3; ++i) {
      const uint64_t v = target[tri[i]];
      if (index[v] < 0) {
        index[v] = static_cast<jint>(verts.size() / 3);
        for (int k = 0; k < 3; ++k) verts.push_back(src[v * props + k]);
      }
      tris[i] = index[v];
    }

    jdoubleArray outVerts = env->NewDoubleArray(static_cast<jsize>(verts.size()));
    jintArray outTris = outVerts ? env->NewIntArray(static_cast<jsize>(tris.size())) : nullptr;
    jclass object = outTris ? env->FindClass("java/lang/Object") : nullptr;
    jobjectArray out = object ? env->NewObjectArray(2, object, nullptr) : nullptr;
    if (!out) return nullptr;  // An OutOfMemoryError is already pending.
    env->SetDoubleArrayRegion(outVerts, 0, static_cast<jsize>(verts.size()), verts.data());
    env->SetIntArrayRegion(outTris, 0, static_cast<jsize>(tris.size()), tris.data());
    env->SetObjectArrayElement(out, 0, outVerts);
    env->SetObjectArrayElement(out, 1, outTris);
    return out;
  });
}

JNI(jdouble, volume)(JNIEnv* env, jclass, jlong handle) {
  return guarded<jdouble>(env, [&] { return manifold_volume(solid(handle)); });
}

JNI(void, close)(JNIEnv*, jclass, jlong handle) { manifold_delete_manifold(solid(handle)); }
