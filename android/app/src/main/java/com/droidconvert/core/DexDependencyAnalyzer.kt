package com.droidconvert.core

import com.reandroid.apk.DexFileInputSource
import com.reandroid.dex.model.DexFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.concurrent.CancellationException

data class DexComponentDependency(
    val sourceComponent: String,
    val targetComponent: String,
    val referencedClassCount: Int
)

data class DexDependencyReport(
    val dexEntryCount: Int,
    val definedClassCount: Int,
    val declaredMethodCount: Int,
    val declaredFieldCount: Int,
    val duplicateClassDefinitions: List<String>,
    val unresolvedPackageTypes: List<String>,
    val crossComponentDependencies: List<DexComponentDependency>,
    val warnings: List<String>
)

/**
 * Uses ARSCLib's DEX parser to build a class-definition and type-reference graph
 * across the installed base/split APK set. This is a feasibility gate, not a
 * decompiler: it never rewrites DEX bytecode.
 */
object DexDependencyAnalyzer {
    fun analyze(componentFiles: List<File>, packageName: String, control: ExportControl? = null): DexDependencyReport {
        val referencesByComponent = linkedMapOf<String, MutableSet<String>>()
        val ownersByType = linkedMapOf<String, MutableSet<String>>()
        val warnings = mutableListOf<String>()
        var dexEntries = 0
        var classCount = 0
        var methodCount = 0
        var fieldCount = 0

        componentFiles.forEachIndexed { componentIndex, file ->
            control?.checkCancelled()
            val componentId = componentIndex.toString() + ":" + file.name
            val references = referencesByComponent.getOrPut(componentId) { linkedSetOf() }
            try {
                ZipFile(file).use { zip ->
                    val entries = mutableListOf<ZipEntry>()
                    val enumeration = zip.entries()
                    while (enumeration.hasMoreElements()) {
                        val entry = enumeration.nextElement()
                        if (!entry.isDirectory && DexFileInputSource.isDexName(entry.name)) {
                            entries += entry
                        }
                    }
                    entries.sortBy { dexNumber(it.name) }
                    entries.forEach { entry ->
                        control?.checkCancelled()
                        try {
                            zip.getInputStream(entry).use { input ->
                                DexFile.read(input).use { dex ->
                                    dexEntries++
                                    for (layout in dex) {
                                        val classes = layout.iterator()
                                        while (classes.hasNext()) {
                                            val dexClass = classes.next()
                                            control?.checkCancelled()
                                            val descriptor = dexClass.key.typeName
                                            ownersByType.getOrPut(descriptor) { linkedSetOf() } += componentId
                                            classCount++
                                            methodCount += dexClass.getDeclaredMethods().asSequence().count()
                                            fieldCount += dexClass.declaredFields().asSequence().count()
                                            val usedTypes = dexClass.usedTypes()
                                            while (usedTypes.hasNext()) {
                                                references += usedTypes.next().typeName
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            warnings += componentId + "!" + entry.name + ": " +
                                (error.message ?: error.javaClass.simpleName)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                warnings += componentId + ": cannot read APK ZIP: " +
                    (error.message ?: error.javaClass.simpleName)
            }
        }

        val duplicates = ownersByType.entries
            .filter { it.value.size > 1 }
            .map { (descriptor, owners) ->
                descriptor + " in " + owners.map { it.substringAfter(':') }.sorted().joinToString()
            }
            .sorted()

        val packagePrefix = "L" + packageName.replace('.', '/') + "/"
        val allDefined = ownersByType.keys
        val unresolved = referencesByComponent.values
            .asSequence()
            .flatten()
            .filter { it.startsWith(packagePrefix) && it !in allDefined }
            .distinct()
            .sorted()
            .toList()

        val edges = mutableListOf<DexComponentDependency>()
        referencesByComponent.forEach { (sourceComponent, references) ->
            val grouped = linkedMapOf<String, MutableSet<String>>()
            references.forEach { reference ->
                ownersByType[reference].orEmpty().forEach { target ->
                    if (target != sourceComponent) grouped.getOrPut(target) { linkedSetOf() } += reference
                }
            }
            grouped.forEach { (target, types) ->
                edges += DexComponentDependency(
                    sourceComponent.substringAfter(':'),
                    target.substringAfter(':'),
                    types.size
                )
            }
        }

        return DexDependencyReport(
            dexEntries,
            classCount,
            methodCount,
            fieldCount,
            duplicates,
            unresolved,
            edges.sortedWith(compareBy({ it.sourceComponent }, { it.targetComponent })),
            warnings
        )
    }

    private fun dexNumber(name: String): Int =
        name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1
}
