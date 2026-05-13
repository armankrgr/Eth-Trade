# AGENTS.md

## Project Overview

This project is a business-oriented application built with a modular architecture.

The codebase should be organized around real domain concepts and workflows.
Every feature should represent a clear responsibility and fit naturally into the overall business model.

The primary goal is to build a maintainable and scalable system that is easy for both developers and AI agents to understand.

---

## Architecture Principles

1. Understand the business problem before writing code.
2. Model real-world concepts and workflows.
3. Keep responsibilities clearly separated.
4. Prefer simple and explicit solutions.
5. Build small, focused, and reviewable changes.
6. Follow existing patterns and conventions.
7. Keep the code easy to understand and modify.

---

## Recommended Development Order

When implementing a new feature, work in this order:

1. Define the business concept.
2. Design the data model.
3. Implement domain logic.
4. Expose application services or APIs.
5. Build the user interface.
6. Add reporting or analytics if needed.
7. Test and validate locally.

---

## Code Organization

The project should be structured by domain concepts rather than technical layers.

Each domain area may contain:

- Models and entities
- Repositories and data access
- Services and business logic
- Controllers or API endpoints
- UI templates or frontend components
- Tests

---

## Coding Guidelines

- Use business terminology in naming.
- Keep methods and classes focused.
- Avoid unnecessary abstractions.
- Reuse existing patterns.
- Minimize side effects.
- Make business rules explicit.
- Do not mix unrelated concerns.

---

## User Interface Principles

- Build practical and business-oriented interfaces.
- Keep layouts compact and information-dense.
- Handle empty states clearly.
- Prioritize usefulness over visual complexity.

---

## Development Workflow

Before committing changes:

1. Ensure the feature solves a clear business problem.
2. Verify only relevant files were modified.
3. Run build and validation commands.
4. Confirm the application works locally.

Before opening a pull request:

1. Keep the change focused.
2. Write a concise explanation.
3. Ensure the code is ready to merge.

---

## AI Agent Guidelines

When working on this project:

1. First understand the business purpose.
2. Identify the correct place for the change.
3. Follow established patterns.
4. Keep modifications minimal and targeted.
5. Avoid speculative refactoring.
6. Respect existing architecture.
7. Validate changes before finalizing.

---

## Core Mindset

Always think in this order:

Business Concept -> Workflow -> Data Model -> Logic -> Interface -> Reporting

The system should reflect how the real-world process works, not just how the technology is organized.

---

## Long-Term Goal

Create a codebase that remains understandable, maintainable, and extensible over time, allowing both developers and AI agents to contribute safely and efficiently.
