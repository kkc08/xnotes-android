package com.xnotes.ui.mock

import kotlin.random.Random

/**
 * Public JEE Main (95 chapters) and JEE Advanced (79 chapters) syllabus index mapping each chapter
 * to its live path on `questions.examside.com`, unit grouping, 2026 ExamSIDE PYQ weightage,
 * Class 11/12 tag, and reduced/out-of-syllabus marker.
 *
 * No question text, answer keys, solutions, or images are bundled here — every PYQ is fetched live
 * on-device from ExamSIDE when the user builds and takes a mock test.
 */
object MockSyllabus {

    private fun main(
        subject: JeeSubject,
        unit: String,
        title: String,
        slug: String,
        weight: Double,
        count: Int,
        cls: Int,
        status: SyllabusStatus = SyllabusStatus.ACTIVE,
    ) = SyllabusChapter(JeeExam.MAIN, subject, unit, title, slug, weight, count, cls, status)

    private fun adv(
        subject: JeeSubject,
        unit: String,
        title: String,
        slug: String,
        weight: Double,
        count: Int,
        cls: Int,
    ) = SyllabusChapter(JeeExam.ADVANCED, subject, unit, title, slug, weight, count, cls, SyllabusStatus.ACTIVE)

    val JEE_MAIN_CHAPTERS: List<SyllabusChapter> = listOf(
        // --- Physics (31) ---
        main(JeeSubject.PHYSICS, "Mechanics", "Units & Measurements", "units-and-measurements", 6.95, 33, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Vector Algebra", "vector-algebra", 0.21, 1, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Motion in a Straight Line", "motion-in-a-straight-line", 1.89, 9, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Motion in a Plane", "motion-in-a-plane", 1.47, 7, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Circular Motion", "circular-motion", 1.26, 6, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Laws of Motion", "laws-of-motion", 2.95, 14, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Work Power & Energy", "work-power-and-energy", 2.53, 12, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Center of Mass and Collision", "center-of-mass", 1.47, 7, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Rotational Motion", "rotational-motion", 5.68, 27, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Mechanical Properties of Solids", "elasticity", 3.16, 15, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Mechanical Properties of Fluids", "fluid-mechanics", 4.21, 20, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Thermal Properties of Matter", "thermal-properties-of-matter", 1.47, 7, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Mechanics", "Thermodynamics", "thermodynamics", 4.00, 19, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Mechanics", "Kinetic Theory of Gases", "kinetic-theory-of-gases", 2.32, 11, 11),
        main(JeeSubject.PHYSICS, "Mechanics", "Simple Harmonic Motion", "simple-harmonic-motion", 2.95, 14, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Mechanics", "Waves", "waves", 1.89, 9, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Mechanics", "Gravitation", "gravitation", 2.11, 10, 11),

        main(JeeSubject.PHYSICS, "Electricity", "Electrostatics", "electrostatics", 5.47, 26, 12),
        main(JeeSubject.PHYSICS, "Electricity", "Current Electricity", "current-electricity", 5.89, 28, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Electricity", "Capacitor", "capacitor", 2.74, 13, 12),
        main(JeeSubject.PHYSICS, "Electricity", "Magnetic Effect of Current", "magnetics", 3.79, 18, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Electricity", "Magnetic Properties of Matter", "magnetic-properties-of-matter", 0.84, 4, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Electricity", "Electromagnetic Induction", "electromagnetic-induction", 3.58, 17, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Electricity", "Alternating Current", "alternating-current", 2.53, 12, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Electricity", "Electromagnetic Waves", "electromagnetic-waves", 3.58, 17, 12),

        main(JeeSubject.PHYSICS, "Optics", "Wave Optics", "wave-optics", 5.05, 24, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Optics", "Geometrical Optics", "geometrical-optics", 7.16, 34, 12),

        main(JeeSubject.PHYSICS, "Modern Physics", "Atoms and Nuclei", "atoms-and-nuclei", 5.05, 24, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Modern Physics", "Dual Nature of Radiation", "dual-nature-of-radiation", 3.37, 16, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Modern Physics", "Semiconductor", "electronic-devices", 4.42, 21, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.PHYSICS, "Modern Physics", "Communication Systems", "communication-systems", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),

        // --- Chemistry (32) ---
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Some Basic Concepts of Chemistry", "some-basic-concepts-of-chemistry", 4.00, 19, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Structure of Atom", "structure-of-atom", 5.47, 26, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Redox Reactions", "redox-reactions", 1.68, 8, 11),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Gaseous State", "gaseous-state", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Chemical Equilibrium", "chemical-equilibrium", 2.95, 14, 11),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Ionic Equilibrium", "ionic-equilibrium", 2.95, 14, 11),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Solutions", "solutions", 4.63, 22, 12),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Thermodynamics", "thermodynamics", 4.63, 22, 11),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Electrochemistry", "electrochemistry", 4.42, 21, 12),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Chemical Kinetics and Nuclear Chemistry", "chemical-kinetics-and-nuclear-chemistry", 5.68, 27, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Solid State", "solid-state", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Physical Chemistry", "Surface Chemistry", "surface-chemistry", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),

        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Periodic Table & Periodicity", "periodic-table-and-periodicity", 3.79, 18, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Chemical Bonding & Molecular Structure", "chemical-bonding-and-molecular-structure", 4.84, 23, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Isolation of Elements", "isolation-of-elements", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Hydrogen", "hydrogen", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "s-Block Elements", "s-block-elements", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "p-Block Elements", "p-block-elements", 3.79, 18, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "d and f Block Elements", "d-and-f-block-elements", 4.21, 20, 12),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Coordination Compounds", "coordination-compounds", 7.58, 36, 12),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Salt Analysis", "salt-analysis", 1.89, 9, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Environmental Chemistry", "environmental-chemistry", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),

        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Basics of Organic Chemistry", "basics-of-organic-chemistry", 6.32, 30, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Hydrocarbons", "hydrocarbons", 5.05, 24, 11),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Haloalkanes and Haloarenes", "haloalkanes-and-haloarenes", 3.16, 15, 12),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Alcohols, Phenols and Ethers", "alcohols-phenols-and-ethers", 2.74, 13, 12),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Aldehydes, Ketones and Carboxylic Acids", "aldehydes-ketones-and-carboxylic-acids", 5.89, 28, 12),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Compounds Containing Nitrogen", "compounds-containing-nitrogen", 5.68, 27, 12),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Polymers", "polymers", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Biomolecules", "biomolecules", 4.42, 21, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Chemistry in Everyday Life", "chemistry-in-everyday-life", 0.00, 0, 12, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.CHEMISTRY, "Organic Chemistry", "Practical Organic Chemistry", "practical-organic-chemistry", 4.21, 20, 12, SyllabusStatus.REDUCED),

        // --- Mathematics (32) ---
        main(JeeSubject.MATHEMATICS, "Algebra", "Sets and Relations", "sets-and-relations", 2.74, 13, 11),
        main(JeeSubject.MATHEMATICS, "Algebra", "Logarithm", "logarithm", 0.63, 3, 11),
        main(JeeSubject.MATHEMATICS, "Algebra", "Quadratic Equation and Inequalities", "quadratic-equation-and-inequalities", 3.16, 15, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Sequences and Series", "sequences-and-series", 6.95, 33, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Mathematical Induction", "mathematical-induction", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.MATHEMATICS, "Algebra", "Binomial Theorem", "binomial-theorem", 3.58, 17, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Matrices and Determinants", "matrices-and-determinants", 6.95, 33, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Permutations and Combinations", "permutations-and-combinations", 4.63, 22, 11),
        main(JeeSubject.MATHEMATICS, "Algebra", "Probability", "probability", 4.00, 19, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Vector Algebra", "vector-algebra", 5.05, 24, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "3D Geometry", "3d-geometry", 6.74, 32, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Complex Numbers", "complex-numbers", 4.00, 19, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Algebra", "Statistics", "statistics", 3.16, 15, 11),
        main(JeeSubject.MATHEMATICS, "Algebra", "Mathematical Reasoning", "mathematical-reasoning", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),

        main(JeeSubject.MATHEMATICS, "Trigonometry", "Trigonometric Ratios and Identities", "trigonometric-ratio-and-identites", 2.53, 12, 11),
        main(JeeSubject.MATHEMATICS, "Trigonometry", "Trigonometric Equations", "trigonometric-functions-and-equations", 1.26, 6, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.MATHEMATICS, "Trigonometry", "Inverse Trigonometric Functions", "inverse-trigonometric-functions", 2.11, 10, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Trigonometry", "Properties of Triangle", "properties-of-triangle", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),
        main(JeeSubject.MATHEMATICS, "Trigonometry", "Height and Distance", "height-and-distance", 0.00, 0, 11, SyllabusStatus.OUT_OF_SYLLABUS),

        main(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Straight Lines and Pair of Straight Lines", "straight-lines-and-pair-of-straight-lines", 2.95, 14, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Circle", "circle", 3.16, 15, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Parabola", "parabola", 2.95, 14, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Ellipse", "ellipse", 3.16, 15, 11, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Hyperbola", "hyperbola", 2.74, 13, 11, SyllabusStatus.REDUCED),

        main(JeeSubject.MATHEMATICS, "Calculus", "Functions", "functions", 4.00, 19, 12),
        main(JeeSubject.MATHEMATICS, "Calculus", "Limits, Continuity and Differentiability", "limits-continuity-and-differentiability", 4.21, 20, 12),
        main(JeeSubject.MATHEMATICS, "Calculus", "Differentiation", "differentiation", 0.42, 2, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Calculus", "Application of Derivatives", "application-of-derivatives", 2.32, 11, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Calculus", "Indefinite Integrals", "indefinite-integrals", 1.47, 7, 12),
        main(JeeSubject.MATHEMATICS, "Calculus", "Definite Integration", "definite-integration", 6.53, 31, 12, SyllabusStatus.REDUCED),
        main(JeeSubject.MATHEMATICS, "Calculus", "Area Under The Curves", "area-under-the-curves", 4.00, 19, 12),
        main(JeeSubject.MATHEMATICS, "Calculus", "Differential Equations", "differential-equations", 4.63, 22, 12, SyllabusStatus.REDUCED),
    )

    val JEE_ADVANCED_CHAPTERS: List<SyllabusChapter> = listOf(
        // --- Physics (23) ---
        adv(JeeSubject.PHYSICS, "Mechanics", "Units & Measurements", "units-and-measurements", 5.88, 2, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Motion", "motion", 2.94, 1, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Laws of Motion", "laws-of-motion", 0.00, 0, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Work Power & Energy", "work-power-and-energy", 0.00, 0, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Impulse & Momentum", "impulse-and-momentum", 0.00, 0, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Rotational Motion", "rotational-motion", 14.71, 5, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Properties of Matter", "properties-of-matter", 2.94, 1, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Heat and Thermodynamics", "heat-and-thermodynamics", 11.76, 4, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Simple Harmonic Motion", "simple-harmonic-motion", 2.94, 1, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Waves", "waves", 2.94, 1, 11),
        adv(JeeSubject.PHYSICS, "Mechanics", "Gravitation", "gravitation", 2.94, 1, 11),

        adv(JeeSubject.PHYSICS, "Electricity", "Electrostatics", "electrostatics", 5.88, 2, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Current Electricity", "current-electricity", 5.88, 2, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Capacitor", "capacitor", 2.94, 1, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Magnetism", "magnetism", 5.88, 2, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Electromagnetic Induction", "electromagnetic-induction", 5.88, 2, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Alternating Current", "alternating-current", 0.00, 0, 12),
        adv(JeeSubject.PHYSICS, "Electricity", "Electromagnetic Waves", "electromagnetic-waves", 2.94, 1, 12),

        adv(JeeSubject.PHYSICS, "Optics", "Geometrical Optics", "geometrical-optics", 8.82, 3, 12),
        adv(JeeSubject.PHYSICS, "Optics", "Wave Optics", "wave-optics", 5.88, 2, 12),

        adv(JeeSubject.PHYSICS, "Modern Physics", "Practical Physics", "practical-physics", 2.94, 1, 11),
        adv(JeeSubject.PHYSICS, "Modern Physics", "Atoms and Nuclei", "atoms-and-nuclei", 5.88, 2, 12),
        adv(JeeSubject.PHYSICS, "Modern Physics", "Dual Nature of Radiation", "dual-nature-of-radiation", 0.00, 0, 12),

        // --- Chemistry (30) ---
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Some Basic Concepts of Chemistry", "some-basic-concepts-of-chemistry", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Structure of Atom", "structure-of-atom", 5.88, 2, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Redox Reactions", "redox-reactions", 2.94, 1, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Gaseous State", "gaseous-state", 2.94, 1, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Chemical Equilibrium", "chemical-equilibrium", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Ionic Equilibrium", "ionic-equilibrium", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Solutions", "solutions", 8.82, 3, 12),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Thermodynamics", "thermodynamics", 5.88, 2, 11),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Chemical Kinetics and Nuclear Chemistry", "chemical-kinetics-and-nuclear-chemistry", 5.88, 2, 12),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Electrochemistry", "electrochemistry", 2.94, 1, 12),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Solid State", "solid-state", 0.00, 0, 12),
        adv(JeeSubject.CHEMISTRY, "Physical Chemistry", "Surface Chemistry", "surface-chemistry", 2.94, 1, 12),

        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Periodic Table & Periodicity", "periodic-table-and-periodicity", 2.94, 1, 11),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Chemical Bonding & Molecular Structure", "chemical-bonding-and-molecular-structure", 8.82, 3, 11),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Isolation of Elements", "isolation-of-elements", 0.00, 0, 12),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Hydrogen", "hydrogen", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "s-Block Elements", "s-block-elements", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "p-Block Elements", "p-block-elements", 5.88, 2, 12),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "d and f Block Elements", "d-and-f-block-elements", 0.00, 0, 12),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Coordination Compounds", "coordination-compounds", 5.88, 2, 12),
        adv(JeeSubject.CHEMISTRY, "Inorganic Chemistry", "Salt Analysis", "salt-analysis", 0.00, 0, 12),

        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Basics of Organic Chemistry", "basics-of-organic-chemistry", 0.00, 0, 11),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Hydrocarbons", "hydrocarbons", 2.94, 1, 11),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Haloalkanes and Haloarenes", "haloalkanes-and-haloarenes", 0.00, 0, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Alcohols, Phenols and Ethers", "alcohols-phenols-and-ethers", 0.00, 0, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Aldehydes, Ketones and Carboxylic Acids", "aldehydes-ketones-and-carboxylic-acids", 17.65, 6, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Compounds Containing Nitrogen", "compounds-containing-nitrogen", 2.94, 1, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Polymers", "polymers", 2.94, 1, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Biomolecules", "biomolecules", 5.88, 2, 12),
        adv(JeeSubject.CHEMISTRY, "Organic Chemistry", "Practical Organic Chemistry", "practical-organic-chemistry", 5.88, 2, 12),

        // --- Mathematics (26) ---
        adv(JeeSubject.MATHEMATICS, "Algebra", "Quadratic Equation and Inequalities", "quadratic-equation-and-inequalities", 2.94, 1, 11),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Sequences and Series", "sequences-and-series", 0.00, 0, 11),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Mathematical Induction and Binomial Theorem", "mathematical-induction-and-binomial-theorem", 0.00, 0, 11),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Matrices and Determinants", "matrices-and-determinants", 5.88, 2, 12),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Permutations and Combinations", "permutations-and-combinations", 5.88, 2, 11),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Probability", "probability", 5.88, 2, 12),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Vector Algebra", "vector-algebra", 5.88, 2, 12),
        adv(JeeSubject.MATHEMATICS, "Algebra", "3D Geometry", "3d-geometry", 5.88, 2, 12),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Statistics", "statistics", 2.94, 1, 11),
        adv(JeeSubject.MATHEMATICS, "Algebra", "Complex Numbers", "complex-numbers", 5.88, 2, 11),

        adv(JeeSubject.MATHEMATICS, "Trigonometry", "Trigonometric Functions & Equations", "trigonometric-functions-and-equations", 8.82, 3, 11),
        adv(JeeSubject.MATHEMATICS, "Trigonometry", "Inverse Trigonometric Functions", "inverse-trigonometric-functions", 2.94, 1, 12),
        adv(JeeSubject.MATHEMATICS, "Trigonometry", "Properties of Triangle", "properties-of-triangle", 0.00, 0, 11),

        adv(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Straight Lines and Pair of Straight Lines", "straight-lines-and-pair-of-straight-lines", 0.00, 0, 11),
        adv(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Circle", "circle", 2.94, 1, 11),
        adv(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Parabola", "parabola", 2.94, 1, 11),
        adv(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Ellipse", "ellipse", 2.94, 1, 11),
        adv(JeeSubject.MATHEMATICS, "Coordinate Geometry", "Hyperbola", "hyperbola", 5.88, 2, 11),

        adv(JeeSubject.MATHEMATICS, "Calculus", "Functions", "functions", 2.94, 1, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Limits, Continuity and Differentiability", "limits-continuity-and-differentiability", 8.82, 3, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Differentiation", "differentiation", 2.94, 1, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Application of Derivatives", "application-of-derivatives", 2.94, 1, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Indefinite Integrals", "indefinite-integrals", 0.00, 0, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Definite Integration", "definite-integration", 2.94, 1, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Application of Integration", "application-of-integration", 5.88, 2, 12),
        adv(JeeSubject.MATHEMATICS, "Calculus", "Differential Equations", "differential-equations", 5.88, 2, 12),
    )

    val SEEDED_MAIN_PAPERS: List<PastPaperRef> = listOf(
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 8th April Evening Shift", "jee-main-2026-online-8th-april-evening-shift", 2026, "Apr 8, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 6th April Evening Shift", "jee-main-2026-online-6th-april-evening-shift", 2026, "Apr 6, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 6th April Morning Shift", "jee-main-2026-online-6th-april-morning-shift", 2026, "Apr 6, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 5th April Evening Shift", "jee-main-2026-online-5th-april-evening-shift", 2026, "Apr 5, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 5th April Morning Shift", "jee-main-2026-online-5th-april-morning-shift", 2026, "Apr 5, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 4th April Evening Shift", "jee-main-2026-online-4th-april-evening-shift", 2026, "Apr 4, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 4th April Morning Shift", "jee-main-2026-online-4th-april-morning-shift", 2026, "Apr 4, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 2nd April Evening Shift", "jee-main-2026-online-2nd-april-evening-shift", 2026, "Apr 2, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 2nd April Morning Shift", "jee-main-2026-online-2nd-april-morning-shift", 2026, "Apr 2, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 28th January Evening Shift", "jee-main-2026-online-28th-january-evening-shift", 2026, "Jan 28, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 28th January Morning Shift", "jee-main-2026-online-28th-january-morning-shift", 2026, "Jan 28, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 24th January Evening Shift", "jee-main-2026-online-24th-january-evening-shift", 2026, "Jan 24, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 24th January Morning Shift", "jee-main-2026-online-24th-january-morning-shift", 2026, "Jan 24, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 23rd January Evening Shift", "jee-main-2026-online-23rd-january-evening-shift", 2026, "Jan 23, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 23rd January Morning Shift", "jee-main-2026-online-23rd-january-morning-shift", 2026, "Jan 23, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 22nd January Evening Shift", "jee-main-2026-online-22nd-january-evening-shift", 2026, "Jan 22, 2026"),
        PastPaperRef(JeeExam.MAIN, "JEE Main 2026 (Online) 22nd January Morning Shift", "jee-main-2026-online-22nd-january-morning-shift", 2026, "Jan 22, 2026"),
    )

    val SEEDED_ADVANCED_PAPERS: List<PastPaperRef> = listOf(
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2026 Paper 2 Online", "jee-advanced-2026-paper-2-online", 2026, "May 17, 2026"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2026 Paper 1 Online", "jee-advanced-2026-paper-1-online", 2026, "May 17, 2026"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2025 Paper 2 Online", "jee-advanced-2025-paper-2-online", 2025, "May 18, 2025"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2025 Paper 1 Online", "jee-advanced-2025-paper-1-online", 2025, "May 18, 2025"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2024 Paper 2 Online", "jee-advanced-2024-paper-2-online", 2024, "May 26, 2024"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2024 Paper 1 Online", "jee-advanced-2024-paper-1-online", 2024, "May 26, 2024"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2023 Paper 2 Online", "jee-advanced-2023-paper-2-online", 2023, "Jun 4, 2023"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2023 Paper 1 Online", "jee-advanced-2023-paper-1-online", 2023, "Jun 4, 2023"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2022 Paper 2 Online", "jee-advanced-2022-paper-2-online", 2022, "Aug 28, 2022"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2022 Paper 1 Online", "jee-advanced-2022-paper-1-online", 2022, "Aug 28, 2022"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2021 Paper 2 Online", "jee-advanced-2021-paper-2-online", 2021, "Oct 3, 2021"),
        PastPaperRef(JeeExam.ADVANCED, "JEE Advanced 2021 Paper 1 Online", "jee-advanced-2021-paper-1-online", 2021, "Oct 3, 2021"),
    )

    fun chaptersFor(exam: JeeExam, includeOutOfSyllabus: Boolean = true): List<SyllabusChapter> {
        val all = if (exam == JeeExam.MAIN) JEE_MAIN_CHAPTERS else JEE_ADVANCED_CHAPTERS
        return if (includeOutOfSyllabus) all else all.filter { it.status != SyllabusStatus.OUT_OF_SYLLABUS }
    }

    fun chaptersFor(
        exam: JeeExam,
        subject: JeeSubject,
        includeOutOfSyllabus: Boolean = true,
    ): List<SyllabusChapter> = chaptersFor(exam, includeOutOfSyllabus).filter { it.subject == subject }

    fun chapterByKey(key: String): SyllabusChapter? =
        JEE_MAIN_CHAPTERS.firstOrNull { it.key == key }
            ?: JEE_ADVANCED_CHAPTERS.firstOrNull { it.key == key }

    fun seededPapersFor(exam: JeeExam): List<PastPaperRef> =
        if (exam == JeeExam.MAIN) SEEDED_MAIN_PAPERS else SEEDED_ADVANCED_PAPERS

    /**
     * Picks up to [maxPerSubject] chapters per subject to fetch during Full Syllabus generation so
     * tests stay fast and polite to ExamSIDE while still reflecting real exam weightage.
     * Custom selections smaller than [maxPerSubject] are returned in full.
     */
    fun chooseChaptersToFetch(
        candidates: List<SyllabusChapter>,
        maxPerSubject: Int,
        samplingMode: SamplingMode,
        rng: Random = Random.Default,
    ): List<SyllabusChapter> {
        if (maxPerSubject <= 0) return emptyList()
        val out = ArrayList<SyllabusChapter>()
        for (subject in JeeSubject.entries) {
            val group = candidates.filter { it.subject == subject }
            if (group.size <= maxPerSubject) {
                out.addAll(group)
            } else {
                out.addAll(weightedSampleWithoutReplacement(group, maxPerSubject, samplingMode, rng))
            }
        }
        return out
    }

    private fun weightedSampleWithoutReplacement(
        items: List<SyllabusChapter>,
        take: Int,
        samplingMode: SamplingMode,
        rng: Random,
    ): List<SyllabusChapter> {
        val remaining = items.toMutableList()
        val picked = ArrayList<SyllabusChapter>(take)
        while (picked.size < take && remaining.isNotEmpty()) {
            val weights = remaining.map { ch ->
                if (samplingMode == SamplingMode.BALANCED) 1.0
                else (ch.weight2026 + 1.25).coerceAtLeast(1.0)
            }
            val total = weights.sum()
            val idx = if (!total.isFinite() || total <= 0.0) {
                rng.nextInt(remaining.size)
            } else {
                var r = rng.nextDouble() * total
                var chosen = remaining.lastIndex
                for (i in weights.indices) {
                    r -= weights[i]
                    if (r <= 0.0) {
                        chosen = i
                        break
                    }
                }
                chosen
            }
            picked.add(remaining.removeAt(idx))
        }
        return picked
    }
}
