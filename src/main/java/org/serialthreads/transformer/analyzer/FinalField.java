package org.serialthreads.transformer.analyzer;

/**
 * Final (non-static) field.
 *
 * @param owner
 *         Internal name of the class used to access the field.
 * @param name
 *         Name of the field.
 * @param desc
 *         Descriptor of the field.
 */
public record FinalField(String owner, String name, String desc) {}
