package com.welinkfacture.mapping;

import io.docflow.api.*;

/**
 * Document cible.
 * <ul>
 *   <li>{@link Input} : saisie par l'utilisateur, avec un {@code defaultValue} optionnel</li>
 *   <li>{@link FromSource} : prélevé dans A par {@code read()}</li>
 *   <li>{@link Computed} : calculé par {@code map()}</li>
 *   <li>{@link Sequence} : numéro auto, format {@code "FAC-{yyyy}-{seq:4}"}</li>
 *   <li>{@link Hidden} : non affiché à l'utilisateur</li>
 *   <li>{@link Format} : patron de formatage pour l'affichage et le rendu</li>
 * </ul>
 */
public record TargetDto(
    @Label("Numéro") @Sequence(format = "DOC-{yyyy}-{seq:4}")
    String numero,

    @Label("Client") @FromSource
    String client
    // TODO: ajoute tes champs
) {}
