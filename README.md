# பெட்டகம் · PETTAGAM

<div align="center">

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:09090f,35:312e81,70:6d28d9,100:06b6d4&height=220&section=header&text=PETTAGAM&fontSize=76&fontColor=ffffff&fontAlignY=40&desc=Content%20Migration%20%7C%20Synchronization%20%7C%20Extensibility&descAlignY=62&descSize=16&animation=fadeIn" width="100%" />

### A powerful, plugin-driven content migration & synchronization platform.

<p>
  <img src="https://readme-typing-svg.demolab.com?font=JetBrains+Mono&weight=600&size=17&duration=3000&pause=1000&color=8B5CF6&center=true&vCenter=true&width=650&lines=Move+content.+Not+complexity.;One+engine.+Multiple+connectors.;Built+for+extensible+data+movement.;Java-powered.+Plugin-driven.+Future-ready." alt="Typing SVG" />
</p>

<p>
  <img src="https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" />
  <img src="https://img.shields.io/badge/Spring_Boot-4.2.1-6DB33F?style=for-the-badge&logo=springboot&logoColor=white" />
  <img src="https://img.shields.io/badge/Maven-Build-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white" />
  <img src="https://img.shields.io/badge/PostgreSQL-Database-4169E1?style=for-the-badge&logo=postgresql&logoColor=white" />
</p>

<p>
  <img src="https://img.shields.io/badge/Architecture-Modular-blueviolet?style=flat-square" />
  <img src="https://img.shields.io/badge/Design-Plugin--Driven-06b6d4?style=flat-square" />
  <img src="https://img.shields.io/badge/Status-Under%20Development-orange?style=flat-square" />
</p>

<br/>

**[ Explore the Architecture ](#-architecture) · [ Modules ](#-the-ecosystem) · [ Tech Stack ](#-technology-stack)**

</div>

---

## ◈ The Vision

**Content should move freely. Infrastructure should stay simple.**

Pettagam (பெட்டகம்) is a Java-based, plugin-driven platform designed to make content migration and synchronization extensible, modular, and manageable.

It aims to provide a unified engine for moving content across different storage systems through independently developed connectors.

Instead of building separate migration logic for every storage provider, Pettagam is designed around a common engine and a pluggable connector ecosystem.

> One platform. Multiple storage systems. A unified migration experience.

---

## ⚡ The Core Idea

<div align="center">

```text
       SOURCE                         DESTINATION
  ┌─────────────────┐             ┌─────────────────┐
  │                 │             │                 │
  │   LOCAL STORAGE │             │     AWS S3      │
  │                 │             │                 │
  └────────┬────────┘             └────────▲────────┘
           │                               │
           ▼                               │
  ┌───────────────────────────────────────────────┐
  │                                               │
  │              PETTAGAM ENGINE                  │
  │                                               │
  │     ┌───────────────────────────────────┐     │
  │     │       Migration Orchestration     │     │
  │     └───────────────────────────────────┘     │
  │                                               │
  │     ┌───────────────────────────────────┐     │
  │     │       Plugin / Connector Layer    │     │
  │     └───────────────────────────────────┘     │
  │                                               │
  │     ┌───────────────────────────────────┐     │
  │     │       Persistence Layer           │     │
  │     └───────────────────────────────────┘     │
  │                                               │
  └───────────────────────────────────────────────┘
                         │
                         ▼
                  ┌────────────┐
                  │ PostgreSQL │
                  └────────────┘
```

*Conceptual architecture illustration.*

</div>

---

## 🧩 The Ecosystem

Pettagam follows a modular architecture where every module has a distinct responsibility.

| Module | Responsibility |
|---|---|
| `pettagam-core` | Core abstractions and shared contracts |
| `pettagam-engine` | Migration and synchronization orchestration |
| `pettagam-persistence` | Data persistence and database integration |
| `pettagam-connector-local` | Local filesystem connectivity |
| `pettagam-connector-s3` | AWS S3 connectivity |
| `pettagam-api` | Application API and external access |

### Module Structure

```text
pettagam/
│
├── pettagam-core/
│   └── Core abstractions & contracts
│
├── pettagam-engine/
│   └── Migration orchestration
│
├── pettagam-persistence/
│   └── Persistence infrastructure
│
├── pettagam-connector-local/
│   └── Local storage connector
│
├── pettagam-connector-s3/
│   └── AWS S3 connector
│
└── pettagam-api/
    └── REST API & application layer
```

---

## 🛠 Technology Stack

<div align="center">

| Technology | Purpose |
|:---:|:---|
| ![Java](https://img.shields.io/badge/Java_25-ED8B00?style=flat-square&logo=openjdk&logoColor=white) | Core language |
| ![Spring](https://img.shields.io/badge/Spring_Boot_4.2.1-6DB33F?style=flat-square&logo=springboot&logoColor=white) | Application framework |
| ![Maven](https://img.shields.io/badge/Maven-C71A36?style=flat-square&logo=apachemaven&logoColor=white) | Build management |
| ![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white) | Relational database |
| ![Spring MVC](https://img.shields.io/badge/Spring_MVC-6DB33F?style=flat-square&logo=spring&logoColor=white) | Web layer |
| ![AWS S3](https://img.shields.io/badge/AWS_S3-FF9900?style=flat-square&logo=amazons3&logoColor=white) | Object storage |

</div>

---

## 🔌 Connector Philosophy

The connector ecosystem is at the heart of Pettagam.

The platform is designed to separate storage-specific operations from the core migration engine.

```text
                  PETTAGAM
                      │
              ┌───────┴───────┐
              │               │
         LOCAL PLUGIN     S3 PLUGIN
              │               │
              ▼               ▼
         Filesystem       AWS Storage
              │               │
              └───────┬───────┘
                      │
                Common Engine
```

**The goal:** Adding another storage provider should mean extending the ecosystem, not rewriting the migration engine.

---

## 🏗 Architecture Principles

| Principle | Philosophy |
|---|---|
| Modular | Independent modules with clear responsibilities |
| Extensible | Connector-oriented architecture |
| Decoupled | Separate engine logic from storage implementations |
| Maintainable | Clear boundaries and reusable abstractions |
| Scalable | Designed with future storage integrations in mind |

---

## 🚀 What's Coming?

Pettagam is actively under development.

The following represents the project roadmap, not a claim that these capabilities are already implemented.

- [x] Initial multi-module project structure
- [x] Technology stack selection
- [ ] Core connector abstractions
- [ ] Local filesystem integration
- [ ] AWS S3 integration
- [ ] Migration orchestration engine
- [ ] Persistence integration
- [ ] REST API implementation
- [ ] Migration monitoring and execution history
- [ ] Additional storage connectors
- [ ] Advanced synchronization capabilities

---

## 📊 Project Identity

<div align="center">

| Attribute | Details |
|:---|:---|
| Project | Pettagam |
| Native Name | பெட்டகம் |
| Category | Content Migration Platform |
| Language | Java |
| Architecture | Plugin-driven, modular |
| Backend | Spring Boot |
| Database | PostgreSQL |
| Storage | Local Filesystem, AWS S3 |
| Current Phase | Backend Development |

</div>

---

<div align="center">

### பெட்டகம் — Built to move content.

*From local storage to cloud. From one system to another.*

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:06b6d4,40:6d28d9,100:09090f&height=120&section=footer" width="100%" />

<sub>Designed with modularity. Driven by extensibility. Powered by Java.</sub>

</div>
