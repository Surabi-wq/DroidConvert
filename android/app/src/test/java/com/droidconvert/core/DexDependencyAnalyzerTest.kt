package com.droidconvert.core

import com.reandroid.dex.common.AccessFlag
import com.reandroid.dex.key.TypeKey
import com.reandroid.dex.key.FieldKey
import com.reandroid.dex.model.DexFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DexDependencyAnalyzerTest {
    @Test
    fun parsesDexAndIndexesDefinedClasses() {
        val dir = Files.createTempDirectory("droidconvert-dex").toFile()
        try {
            val apk = File(dir, "base.apk")
            writeApkWithDex(apk, "Lcom/example/app/Main;")
            val report = DexDependencyAnalyzer.analyze(listOf(apk), "com.example.app")
            assertEquals(1, report.dexEntryCount)
            assertEquals(1, report.definedClassCount)
            assertTrue(report.warnings.isEmpty())
            assertTrue(report.duplicateClassDefinitions.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun buildsCrossSplitClassDependencyEdges() {
        val dir = Files.createTempDirectory("droidconvert-dex-edges").toFile()
        try {
            val base = File(dir, "base.apk")
            val feature = File(dir, "split_feature.apk")
            writeApkWithDex(base, "Lcom/example/app/Shared;")
            writeApkWithDex(
                feature,
                "Lcom/example/app/Feature;",
                "Lcom/example/app/Feature;->shared:Lcom/example/app/Shared;"
            )
            val report = DexDependencyAnalyzer.analyze(listOf(base, feature), "com.example.app")
            assertTrue(report.crossComponentDependencies.any {
                it.sourceComponent == "split_feature.apk" &&
                    it.targetComponent == "base.apk" &&
                    it.referencedClassCount > 0
            })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectsDuplicateClassDefinitionsAcrossSplitComponents() {
        val dir = Files.createTempDirectory("droidconvert-dex-duplicates").toFile()
        try {
            val base = File(dir, "base.apk")
            val feature = File(dir, "split_feature.apk")
            val descriptor = "Lcom/example/app/Shared;"
            writeApkWithDex(base, descriptor)
            writeApkWithDex(feature, descriptor)
            val report = DexDependencyAnalyzer.analyze(listOf(base, feature), "com.example.app")
            assertEquals(2, report.definedClassCount)
            assertTrue(report.duplicateClassDefinitions.any { it.contains(descriptor) })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun writeApkWithDex(apk: File, classDescriptor: String, fieldDescriptor: String? = null) {
        val dex = DexFile.createDefault()
        try {
            val clazz = dex.getOrCreateFirst().getOrCreateClass(TypeKey(classDescriptor))
            clazz.addAccessFlag(AccessFlag.PUBLIC)
            clazz.setSuperClass(TypeKey.OBJECT)
            if (fieldDescriptor != null) clazz.getOrCreateStaticField(FieldKey.parse(fieldDescriptor))
            dex.clearUnused()
            dex.clearEmptySections()
            dex.refreshFull()
            val bytes = ByteArrayOutputStream().use { output ->
                dex.write(output)
                output.toByteArray()
            }
            ZipOutputStream(apk.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(bytes)
                zip.closeEntry()
            }
        } finally {
            dex.close()
        }
    }
}
