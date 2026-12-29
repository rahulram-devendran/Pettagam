# பெட்டகம் · PETTAGAM

\<div align="center">

\<img src="[https://capsule-render.vercel.app/api?type=waving&color=0:09090f,30:312e81,70:7c3aed,100:06b6d4&height=230&section=header&text=PETTAGAM&fontSize=85&fontColor=ffffff&fontAlignY=40&desc=THE%20CONTENT%20MIGRATION%20ECOSYSTEM&descAlignY=63&descSize=16&animation=fadeIn](https://capsule-render.vercel.app/api?type=waving\&color=0:09090f,30:312e81,70:7c3aed,100:06b6d4\&height=230\&section=header\&text=PETTAGAM\&fontSize=85\&fontColor=ffffff\&fontAlignY=40\&desc=THE%20CONTENT%20MIGRATION%20ECOSYSTEM\&descAlignY=63\&descSize=16\&animation=fadeIn)" width="100%"/>

### Move Content. Connect Systems. Simplify Everything.

\<p> \<img src="[https://readme-typing-svg.demolab.com?font=JetBrains+Mono&weight=600&size=16&duration=2800&pause=900&color=A78BFA&center=true&vCenter=true&width=700&lines=One+Engine.+Multiple+Connectors.;Content+Migration+Made+Extensible.;Bridging+Storage+Systems.;Built+with+Java.+Powered+by+Modularity](https://readme-typing-svg.demolab.com?font=JetBrains+Mono\&weight=600\&size=16\&duration=2800\&pause=900\&color=A78BFA\&center=true\&vCenter=true\&width=700\&lines=One+Engine.+Multiple+Connectors.;Content+Migration+Made+Extensible.;Bridging+Storage+Systems.;Built+with+Java.+Powered+by+Modularity)." /> \</p>

\<br/>

\<img src="[https://img.shields.io/badge/Java-25-orange?style=for-the-badge&logo=openjdk&logoColor=white](https://img.shields.io/badge/Java-25-orange?style=for-the-badge\&logo=openjdk\&logoColor=white)"/>
\<img src="[https://img.shields.io/badge/Spring_Boot-4.2.1-6DB33F?style=for-the-badge&logo=springboot&logoColor=white](https://img.shields.io/badge/Spring_Boot-4.2.1-6DB33F?style=for-the-badge\&logo=springboot\&logoColor=white)"/>
\<img src="[https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge&logo=postgresql&logoColor=white](https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge\&logo=postgresql\&logoColor=white)"/>
\<img src="[https://img.shields.io/badge/AWS_S3-FF9900?style=for-the-badge&logo=amazons3&logoColor=white](https://img.shields.io/badge/AWS_S3-FF9900?style=for-the-badge\&logo=amazons3\&logoColor=white)"/>

\<br/>\<br/>

**A plugin-driven Java platform for content migration and synchronization across storage systems.**

\</div>

---

## ◈ About Pettagam

**Pettagam (பெட்டகம்)** — meaning *repository, treasury, or storage chest* — is a modular content migration and synchronization platform built to connect different storage environments through a unified architecture.

Designed around extensibility and separation of concerns, Pettagam brings storage connectivity, migration orchestration, and persistence together into one cohesive ecosystem.

Whether content lives in a local filesystem or cloud object storage, Pettagam provides a common foundation for working across storage systems.

\<div align="center">

### ONE PLATFORM. INFINITE POSSIBILITIES.

\</div>

---

## ⚡ The Architecture

\<div align="center">

```mermaid
flowchart TB
    API["◈ PETTAGAM API"]

    ENGINE["⚙ PETTAGAM ENGINE"]

    CORE["◇ PETTAGAM CORE"]

    LOCAL["📁 LOCAL CONNECTOR"]
    S3["☁ AWS S3 CONNECTOR"]

    DB["◉ POSTGRESQL"]

    API --> ENGINE
    ENGINE --> CORE
    ENGINE --> LOCAL
    ENGINE --> S3
    ENGINE --> DB

    LOCAL --> ENGINE
    S3 --> ENGINE

    style API fill:#312e81,color:#fff,stroke:#8b5cf6
    style ENGINE fill:#4c1d95,color:#fff,stroke:#a78bfa
    style CORE fill:#164e63,color:#fff,stroke:#06b6d4
    style LOCAL fill:#1e293b,color:#fff,stroke:#38bdf8
    style S3 fill:#1e293b,color:#fff,stroke:#38bdf8
    style DB fill:#1e293b,color:#fff,stroke:#38bdf8
```

\</div>

---

## 🧩 The Ecosystem

Six modules. One unified platform.

### ◇ Core Modules

| Module                 | Description                                                                 |
| ---------------------- | --------------------------------------------------------------------------- |
| `pettagam-core`        | Shared abstractions, interfaces and foundational components.                |
| `pettagam-engine`      | Central engine responsible for migration and synchronization orchestration. |
| `pettagam-persistence` | Persistence infrastructure and database integration.                        |

### 🔌 Connector Modules

| Module                     | Description                                 |
| -------------------------- | ------------------------------------------- |
| `pettagam-connector-local` | Connectivity with local filesystem storage. |
| `pettagam-connector-s3`    | Integration with Amazon S3 object storage.  |

### 🌐 Application Module

| Module         | Description                                 |
| -------------- | ------------------------------------------- |
| `pettagam-api` | Application entry point and REST API layer. |

---

## 🔌 The Connector Ecosystem

\<div align="center">

```text
                  ┌──────────────────────┐
                  │                      │
                  │      PETTAGAM        │
                  │                      │
                  │   Unified Engine     │
                  │                      │
                  └──────────┬───────────┘
                             │
                  ┌──────────┴───────────┐
                  │                      │
           ┌──────▼──────┐       ┌───────▼──────┐
           │             │       │              │
           │   LOCAL     │       │    AWS S3    │
           │  CONNECTOR  │       │  CONNECTOR   │
           │             │       │              │
           └──────┬──────┘       └───────┬──────┘
                  │                      │
           ┌──────▼──────┐       ┌───────▼──────┐
           │             │       │              │
           │ Filesystem  │       │ Object Store │
           │             │       │              │
           └─────────────┘       └──────────────┘
```

\</div>

Storage-specific integrations are separated from the central migration engine through a connector-oriented design.

This creates a common foundation for integrating different storage backends without coupling storage-specific implementation details to the engine.

---

## 🛠 Technology Universe

\<div align="center">

| Technology | Role                            |
| ---------- | ------------------------------- |
|            | Programming language            |
|            | Application framework           |
|            | Build and dependency management |
|            | Relational database             |
|            | Web architecture                |
|            | Object storage                  |

\</div>

---

## 🧠 Engineering Philosophy

\<div align="center">

|                   ◈ MODULARITY                   |              ◈ EXTENSIBILITY             |
| :----------------------------------------------: | :--------------------------------------: |
| Independent modules with clear responsibilities. | Storage integrations through connectors. |

|               ◈ ABSTRACTION              |                     ◈ SEPARATION                     |
| :--------------------------------------: | :--------------------------------------------------: |
| Common contracts across storage systems. | Engine logic independent of storage implementations. |

\</div>

---

## 📂 Project Structure

```text
pettagam/
│
├── pettagam-core/
│
├── pettagam-engine/
│
├── pettagam-persistence/
│
├── pettagam-connector-local/
│
├── pettagam-connector-s3/
│
└── pettagam-api/
```

---

\<div align="center">

## பெட்டகம்

### CONTENT WITHOUT BOUNDARIES.

**One Engine · Multiple Connectors · Unified Architecture**

\<br/>

\<img src="[https://capsule-render.vercel.app/api?type=waving&color=0:06b6d4,35:4c1d95,75:312e81,100:09090f&height=150&section=footer](https://capsule-render.vercel.app/api?type=waving\&color=0:06b6d4,35:4c1d95,75:312e81,100:09090f\&height=150\&section=footer)" width="100%"/>

\<sub>Java 25 · Spring Boot · PostgreSQL · AWS S3\</sub>

\</div>
