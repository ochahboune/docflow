---
title: "Docflow — Guide d'installation et d'utilisation"
author: "Aryamind Technologies"
date: "2026"
geometry: margin=15mm
fontsize: 10pt
mainfont: "DejaVu Sans"
---

## 1. Installation

Exécutez `Docflow-Setup-<version>.exe`. Le programme s'installe pour votre compte
Windows uniquement, sans droits administrateur. Les fichiers générés et la base
sont conservés sous `%LOCALAPPDATA%\Docflow` ; le programme sous
`%LOCALAPPDATA%\Programs\Docflow`.

## 2. Licence

À la première ouverture, Docflow fonctionne en **mode lecture seule** tant
qu'aucune licence valide n'est installée. Placez le fichier `licence.json`
fourni par Aryamind dans `%LOCALAPPDATA%\Docflow\data\` (l'assistant d'installation
peut le copier pour vous) et redémarrez Docflow. Un bandeau orange s'affiche
30 jours avant expiration ; un bandeau rouge pendant les 7 jours de grâce ; puis
Docflow repasse en lecture seule.

## 3. Créer et émettre une facture

1. Lancez Docflow (icône du bureau ou menu Démarrer).
2. Dans la page d'accueil, choisissez la transformation (p. ex. **Welink CRA → Facture**).
3. Déposez le ou les documents source (glisser-déposer ou clic sur la zone).
4. Vérifiez / éditez les valeurs proposées. Les champs calculés se mettent à jour
   automatiquement.
5. Cliquez **Enregistrer en brouillon** : aucun numéro n'est consommé, le DOCX et
   le PDF obtenus portent un filigrane *BROUILLON*.
6. Ouvrez l'onglet **Historique**. Sur la ligne du brouillon, cliquez **Émettre** :
   Docflow attribue atomiquement le prochain numéro (`FAC-AAAA-NNN`), remplace le
   DOCX + PDF sans filigrane et calcule leur empreinte SHA-256.

## 4. Annuler (avoir)

Dans l'Historique, cliquez **Annuler** sur une facture émise : Docflow génère un
avoir (`AV-AAAA-NNN`) avec les montants inversés, et la facture d'origine
devient *ANNULEE*. Rien n'est jamais supprimé.

## 5. Sauvegardes et restauration

Une sauvegarde automatique est écrite chaque jour à 03 h 30 sous
`%LOCALAPPDATA%\Docflow\backups\` (ou le dossier choisi à l'installation).
Dans **À propos**, boutons **Sauvegarder maintenant** et **Restaurer…** pour
exporter / importer manuellement. Une restauration redémarre Docflow
automatiquement.

## 6. Vérifier l'intégrité des fichiers émis

**À propos → Vérifier l'intégrité** : Docflow compare chaque DOCX / PDF émis à
son empreinte SHA-256 enregistrée au moment de l'émission, et liste les fichiers
manquants ou modifiés.

## 7. Diagnostic et support

**À propos → Exporter un diagnostic** : zip contenant les journaux des 7 derniers
jours, la version du moteur, le statut de la licence et la liste des modules.
Aucun document ni donnée client n'est inclus. Joignez ce zip à votre demande
d'assistance.

**Contact** : support@aryamind.ma — Rabat, Maroc.
