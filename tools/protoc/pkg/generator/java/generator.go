/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */

// Package java generates Java code from Tars IDL
package java

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"github.com/TarsCloud/TarsCpp/tools/tarsc-go/pkg/ast"
)

const (
	// ModeAll generates Prx, PrxCallback, and Servant interfaces (default for standalone CLI).
	ModeAll = "all"
	// ModeServant generates only Servant interfaces (tars-maven-plugin servant=true).
	ModeServant = "servant"
	// ModeClient generates only Prx and PrxCallback interfaces (tars-maven-plugin servant=false).
	ModeClient = "client"
)

// Generator generates Java code compatible with TarsJava 2.0.0 (zero-reflection static RPC).
type Generator struct {
	baseDir         string
	packagePrefix   string
	packageOverride string
	mode            string
	enums           map[string]bool
	enumByMember    map[string]string // member name -> "Ns::EnumName"
	enumPkgByName   map[string]string // "EnumName" or "Ns::EnumName" -> package name
	docNamespaces   map[string]bool   // lowercase namespace names declared in primary document
	cacheCounter    int
}

// NewGenerator creates a new Java generator.
func NewGenerator(baseDir string) *Generator {
	return &Generator{
		baseDir:         baseDir,
		packagePrefix:   "",
		packageOverride: "",
		mode:            ModeAll,
		enums:           make(map[string]bool),
		enumByMember:    make(map[string]string),
		enumPkgByName:   make(map[string]string),
		docNamespaces:   make(map[string]bool),
	}
}

// SetPackagePrefix sets the Java package prefix (e.g. "com.qq.tars.quickstart.server.").
func (g *Generator) SetPackagePrefix(prefix string) {
	g.packagePrefix = strings.TrimSpace(prefix)
}

// SetPackageName sets an exact Java package override for the document's namespace(s)
// without appending the lowercased IDL module name (e.g. "com.qq.tars.support.admin").
func (g *Generator) SetPackageName(pkg string) {
	g.packageOverride = strings.TrimSpace(pkg)
}

// SetServantMode sets whether to generate Servant only (true) or client/all interfaces (false).
func (g *Generator) SetServantMode(isServant bool) {
	if isServant {
		g.mode = ModeServant
	} else {
		g.mode = ModeClient
	}
}

// SetMode sets the interface generation mode: "all", "servant", or "client".
func (g *Generator) SetMode(mode string) error {
	switch strings.ToLower(strings.TrimSpace(mode)) {
	case "", ModeAll:
		g.mode = ModeAll
	case ModeServant:
		g.mode = ModeServant
	case ModeClient:
		g.mode = ModeClient
	default:
		return fmt.Errorf("unsupported java mode %q (expected: all, servant, client)", mode)
	}
	return nil
}

// Generate generates Java code for the document.
func (g *Generator) Generate(doc *ast.Document, baseName string) error {
	// Record namespaces declared in the primary document (used when packageOverride is set)
	g.docNamespaces = make(map[string]bool, len(doc.Namespaces))
	for _, ns := range doc.Namespaces {
		g.docNamespaces[strings.ToLower(ns.Name)] = true
	}

	// First pass: collect all enums (including those from #include files)
	for _, ns := range doc.IncludedNamespaces {
		g.registerEnums(ns)
	}
	for _, ns := range doc.Namespaces {
		g.registerEnums(ns)
	}

	for _, ns := range doc.Namespaces {
		if err := g.generateNamespace(doc, ns); err != nil {
			return err
		}
	}
	return nil
}

func (g *Generator) registerEnums(ns *ast.Namespace) {
	pkg := g.getPackageNameByName(ns.Name)
	for _, e := range ns.Enums {
		full := ns.Name + "::" + e.Name
		g.enums[e.Name] = true
		g.enums[full] = true
		g.enumPkgByName[e.Name] = pkg
		g.enumPkgByName[full] = pkg
		for _, m := range e.Members {
			g.enumByMember[m.Name] = full
			g.enumByMember[ns.Name+"::"+m.Name] = full
		}
	}
}

func (g *Generator) generateNamespace(doc *ast.Document, ns *ast.Namespace) error {
	// Generate constants interface
	if len(ns.Consts) > 0 {
		if err := g.generateConstFile(ns); err != nil {
			return err
		}
	}

	// Generate each enum as a separate file
	for _, e := range ns.Enums {
		if err := g.generateEnumFile(ns, e); err != nil {
			return err
		}
	}

	// Generate each struct as a separate file
	for _, s := range ns.Structs {
		if err := g.generateStructFile(ns, s); err != nil {
			return err
		}
	}

	// Generate each interface according to mode
	for _, iface := range ns.Interfaces {
		switch g.mode {
		case ModeServant:
			if err := g.generateServantFile(ns, iface); err != nil {
				return err
			}
			if err := g.generateServantDispatcherFile(ns, iface); err != nil {
				return err
			}
		case ModeClient:
			if err := g.generatePrxFile(ns, iface); err != nil {
				return err
			}
			if err := g.generatePrxProxyFile(ns, iface); err != nil {
				return err
			}
			if err := g.generatePrxCallbackFile(ns, iface); err != nil {
				return err
			}
		default: // ModeAll
			if err := g.generatePrxFile(ns, iface); err != nil {
				return err
			}
			if err := g.generatePrxProxyFile(ns, iface); err != nil {
				return err
			}
			if err := g.generatePrxCallbackFile(ns, iface); err != nil {
				return err
			}
			if err := g.generateServantFile(ns, iface); err != nil {
				return err
			}
			if err := g.generateServantDispatcherFile(ns, iface); err != nil {
				return err
			}
		}
	}

	return nil
}

func (g *Generator) printHead(sb *strings.Builder) {
	sb.WriteString("// **********************************************************************\n")
	sb.WriteString("// This file was generated by a TARS parser!\n")
	sb.WriteString("// TARS version 2.0.0.\n")
	sb.WriteString("// **********************************************************************\n\n")
}

func (g *Generator) getPackageName(ns *ast.Namespace) string {
	return g.getPackageNameByName(ns.Name)
}

func (g *Generator) getPackageNameByName(nsName string) string {
	if g.packageOverride != "" && (len(g.docNamespaces) == 0 || g.docNamespaces[strings.ToLower(nsName)]) {
		return g.packageOverride
	}
	if g.packagePrefix != "" {
		prefix := g.packagePrefix
		if !strings.HasSuffix(prefix, ".") {
			prefix += "."
		}
		return prefix + strings.ToLower(nsName)
	}
	return strings.ToLower(nsName)
}

func (g *Generator) generateConstFile(ns *ast.Namespace) error {
	var sb strings.Builder

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	constClass := firstUpStr(ns.Name) + "Const"
	sb.WriteString(fmt.Sprintf("public interface %s {\n\n", constClass))

	for _, c := range ns.Consts {
		javaType := g.toJavaType(ns, c.Type)
		value := g.formatLiteralValue(ns, c.Type, c.Value)
		sb.WriteString(fmt.Sprintf("    public static final %s %s = %s;\n\n", javaType, c.Name, value))
	}

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, constClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) generateStructFile(ns *ast.Namespace, s *ast.Struct) error {
	var sb strings.Builder
	g.cacheCounter = 0

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	// Imports
	sb.WriteString("import com.qq.tars.protocol.util.*;\n")
	sb.WriteString("import com.qq.tars.protocol.annotation.*;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.*;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.annotation.*;\n\n")

	// Class declaration
	sb.WriteString("@TarsStruct\n")
	if len(s.Keys) > 0 {
		sb.WriteString(fmt.Sprintf("public class %s extends TarsStructBase implements Comparable<%s> {\n\n", s.Name, s.Name))
	} else {
		sb.WriteString(fmt.Sprintf("public class %s extends TarsStructBase {\n\n", s.Name))
	}

	// Fields with annotations
	for _, f := range s.Fields {
		javaType := g.toJavaType(ns, f.Type)
		required := "false"
		if f.IsRequired {
			required = "true"
		}
		sb.WriteString(fmt.Sprintf("    @TarsStructProperty(order = %d, isRequire = %s)\n", f.Tag, required))
		defaultVal := g.getJavaDefault(ns, f)
		sb.WriteString(fmt.Sprintf("    public %s %s = %s;\n\n", javaType, f.Name, defaultVal))
	}

	// Getters and Setters
	for _, f := range s.Fields {
		javaType := g.toJavaType(ns, f.Type)
		getterName := fieldGetter(f.Name, f.Type)
		setterName := fieldSetter(f.Name, f.Type)

		sb.WriteString(fmt.Sprintf("    public %s %s() {\n", javaType, getterName))
		sb.WriteString(fmt.Sprintf("        return %s;\n", f.Name))
		sb.WriteString("    }\n\n")

		sb.WriteString(fmt.Sprintf("    public void %s(%s %s) {\n", setterName, javaType, f.Name))
		sb.WriteString(fmt.Sprintf("        this.%s = %s;\n", f.Name, f.Name))
		sb.WriteString("    }\n\n")
	}

	// Default constructor
	sb.WriteString(fmt.Sprintf("    public %s() {\n    }\n\n", s.Name))

	// Full constructor
	if len(s.Fields) > 0 {
		sb.WriteString(fmt.Sprintf("    public %s(", s.Name))
		for i, f := range s.Fields {
			if i > 0 {
				sb.WriteString(", ")
			}
			sb.WriteString(fmt.Sprintf("%s %s", g.toJavaType(ns, f.Type), f.Name))
		}
		sb.WriteString(") {\n")
		for _, f := range s.Fields {
			sb.WriteString(fmt.Sprintf("        this.%s = %s;\n", f.Name, f.Name))
		}
		sb.WriteString("    }\n\n")
	}

	// compareTo() for structs with keys
	if len(s.Keys) > 0 {
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public int compareTo(%s o) {\n", s.Name))
		sb.WriteString("        int c = 0;\n")
		for _, k := range s.Keys {
			sb.WriteString(fmt.Sprintf("        if ((c = TarsUtil.compareTo(this.%s, o.%s)) != 0) {\n", k, k))
			sb.WriteString("            return c;\n")
			sb.WriteString("        }\n")
		}
		sb.WriteString("        return 0;\n")
		sb.WriteString("    }\n\n")
	}

	// hashCode()
	sb.WriteString("    @Override\n")
	sb.WriteString("    public int hashCode() {\n")
	sb.WriteString("        final int prime = 31;\n")
	sb.WriteString("        int result = 1;\n")
	if len(s.Keys) > 0 {
		for _, k := range s.Keys {
			sb.WriteString(fmt.Sprintf("        result = prime * result + TarsUtil.hashCode(this.%s);\n", k))
		}
	} else {
		for _, f := range s.Fields {
			sb.WriteString(fmt.Sprintf("        result = prime * result + TarsUtil.hashCode(this.%s);\n", f.Name))
		}
	}
	sb.WriteString("        return result;\n")
	sb.WriteString("    }\n\n")

	// equals()
	sb.WriteString("    @Override\n")
	sb.WriteString("    public boolean equals(Object obj) {\n")
	sb.WriteString("        if (this == obj) {\n")
	sb.WriteString("            return true;\n")
	sb.WriteString("        }\n")
	sb.WriteString("        if (obj == null) {\n")
	sb.WriteString("            return false;\n")
	sb.WriteString("        }\n")
	sb.WriteString(fmt.Sprintf("        if (!(obj instanceof %s)) {\n", s.Name))
	sb.WriteString("            return false;\n")
	sb.WriteString("        }\n")
	sb.WriteString(fmt.Sprintf("        %s other = (%s) obj;\n", s.Name, s.Name))
	if len(s.Keys) > 0 {
		sb.WriteString("        return (\n")
		for i, k := range s.Keys {
			suffix := ""
			if i < len(s.Keys)-1 {
				suffix = " &&"
			}
			sb.WriteString(fmt.Sprintf("            TarsUtil.equals(this.%s, other.%s)%s\n", k, k, suffix))
		}
		sb.WriteString("        );\n")
	} else if len(s.Fields) > 0 {
		sb.WriteString("        return (\n")
		for i, f := range s.Fields {
			suffix := ""
			if i < len(s.Fields)-1 {
				suffix = " &&"
			}
			sb.WriteString(fmt.Sprintf("            TarsUtil.equals(this.%s, other.%s)%s\n", f.Name, f.Name, suffix))
		}
		sb.WriteString("        );\n")
	} else {
		sb.WriteString("        return true;\n")
	}
	sb.WriteString("    }\n\n")

	// toString()
	sb.WriteString("    @Override\n")
	sb.WriteString("    public String toString() {\n")
	sb.WriteString(fmt.Sprintf("        StringBuilder sb = new StringBuilder(\"%s(\");\n", s.Name))
	for i, f := range s.Fields {
		if i > 0 {
			sb.WriteString("        sb.append(\", \");\n")
		}
		sb.WriteString(fmt.Sprintf("        sb.append(\"%s:\");\n", f.Name))
		if g.typeCanBeNull(f.Type) {
			sb.WriteString(fmt.Sprintf("        if (this.%s == null) {\n", f.Name))
			sb.WriteString("            sb.append(\"null\");\n")
			sb.WriteString("        } else {\n")
			sb.WriteString(fmt.Sprintf("            sb.append(this.%s);\n", f.Name))
			sb.WriteString("        }\n")
		} else {
			sb.WriteString(fmt.Sprintf("        sb.append(this.%s);\n", f.Name))
		}
	}
	sb.WriteString("        sb.append(\")\");\n")
	sb.WriteString("        return sb.toString();\n")
	sb.WriteString("    }\n\n")

	// newInit() for fast zero-reflection instantiation
	sb.WriteString("    @Override\n")
	sb.WriteString("    public TarsStructBase newInit() {\n")
	sb.WriteString(fmt.Sprintf("        return new %s();\n", s.Name))
	sb.WriteString("    }\n\n")

	// writeTo()
	sb.WriteString("    @Override\n")
	sb.WriteString("    public void writeTo(TarsOutputStream _os) {\n")
	for _, f := range s.Fields {
		if mt, ok := f.Type.(*ast.MapType); ok {
			kType := g.toJavaBoxedType(ns, mt.KeyType)
			vType := g.toJavaBoxedType(ns, mt.ValueType)
			if !f.IsRequired {
				sb.WriteString(fmt.Sprintf("        if (null != this.%s) {\n", f.Name))
				sb.WriteString(fmt.Sprintf("            _os.writeHead(TarsStructBase.MAP, %d);\n", f.Tag))
				sb.WriteString(fmt.Sprintf("            if (this.%s.isEmpty()) {\n", f.Name))
				sb.WriteString("                _os.write(0, 0);\n")
				sb.WriteString("            } else {\n")
				sb.WriteString(fmt.Sprintf("                _os.write(this.%s.size(), 0);\n", f.Name))
				sb.WriteString(fmt.Sprintf("                for (java.util.Map.Entry<%s, %s> _e : this.%s.entrySet()) {\n", kType, vType, f.Name))
				sb.WriteString("                    _os.write(_e.getKey(), 0);\n")
				sb.WriteString("                    _os.write(_e.getValue(), 1);\n")
				sb.WriteString("                }\n")
				sb.WriteString("            }\n")
				sb.WriteString("        }\n")
			} else {
				sb.WriteString(fmt.Sprintf("        _os.writeHead(TarsStructBase.MAP, %d);\n", f.Tag))
				sb.WriteString(fmt.Sprintf("        if (null == this.%s || this.%s.isEmpty()) {\n", f.Name, f.Name))
				sb.WriteString("            _os.write(0, 0);\n")
				sb.WriteString("        } else {\n")
				sb.WriteString(fmt.Sprintf("            _os.write(this.%s.size(), 0);\n", f.Name))
				sb.WriteString(fmt.Sprintf("            for (java.util.Map.Entry<%s, %s> _e : this.%s.entrySet()) {\n", kType, vType, f.Name))
				sb.WriteString("                _os.write(_e.getKey(), 0);\n")
				sb.WriteString("                _os.write(_e.getValue(), 1);\n")
				sb.WriteString("            }\n")
				sb.WriteString("        }\n")
			}
		} else if vt, ok := f.Type.(*ast.VectorType); ok && !g.isByteVector(vt) {
			elemType := g.toJavaBoxedType(ns, vt.ElementType)
			if !f.IsRequired {
				sb.WriteString(fmt.Sprintf("        if (null != this.%s) {\n", f.Name))
				sb.WriteString(fmt.Sprintf("            _os.writeHead(TarsStructBase.LIST, %d);\n", f.Tag))
				sb.WriteString(fmt.Sprintf("            int _size = this.%s.size();\n", f.Name))
				sb.WriteString("            _os.write(_size, 0);\n")
				sb.WriteString("            if (_size > 0) {\n")
				sb.WriteString(fmt.Sprintf("                if (this.%s instanceof java.util.RandomAccess) {\n", f.Name))
				sb.WriteString("                    for (int _i = 0; _i < _size; _i++) {\n")
				sb.WriteString(fmt.Sprintf("                        _os.write(this.%s.get(_i), 0);\n", f.Name))
				sb.WriteString("                    }\n")
				sb.WriteString("                } else {\n")
				sb.WriteString(fmt.Sprintf("                    for (%s _e : this.%s) {\n", elemType, f.Name))
				sb.WriteString("                        _os.write(_e, 0);\n")
				sb.WriteString("                    }\n")
				sb.WriteString("                }\n")
				sb.WriteString("            }\n")
				sb.WriteString("        }\n")
			} else {
				sb.WriteString(fmt.Sprintf("        _os.writeHead(TarsStructBase.LIST, %d);\n", f.Tag))
				sb.WriteString(fmt.Sprintf("        if (null == this.%s || this.%s.isEmpty()) {\n", f.Name, f.Name))
				sb.WriteString("            _os.write(0, 0);\n")
				sb.WriteString("        } else {\n")
				sb.WriteString(fmt.Sprintf("            int _size = this.%s.size();\n", f.Name))
				sb.WriteString("            _os.write(_size, 0);\n")
				sb.WriteString(fmt.Sprintf("            if (this.%s instanceof java.util.RandomAccess) {\n", f.Name))
				sb.WriteString("                for (int _i = 0; _i < _size; _i++) {\n")
				sb.WriteString(fmt.Sprintf("                    _os.write(this.%s.get(_i), 0);\n", f.Name))
				sb.WriteString("                }\n")
				sb.WriteString("            } else {\n")
				sb.WriteString(fmt.Sprintf("                for (%s _e : this.%s) {\n", elemType, f.Name))
				sb.WriteString("                    _os.write(_e, 0);\n")
				sb.WriteString("                }\n")
				sb.WriteString("            }\n")
				sb.WriteString("        }\n")
			}
		} else if !f.IsRequired && g.typeCanBeNull(f.Type) {
			sb.WriteString(fmt.Sprintf("        if (null != this.%s) {\n", f.Name))
			sb.WriteString(fmt.Sprintf("            _os.write(this.%s, %d);\n", f.Name, f.Tag))
			sb.WriteString("        }\n")
		} else {
			sb.WriteString(fmt.Sprintf("        _os.write(this.%s, %d);\n", f.Name, f.Tag))
		}
	}
	sb.WriteString("    }\n\n")

	// Cache variables for complex types (structs, maps, vectors)
	for _, f := range s.Fields {
		if g.needsCacheVar(f.Type) {
			memberName := "cache_" + f.Name
			sb.WriteString(fmt.Sprintf("    static %s %s;\n", g.toJavaType(ns, f.Type), memberName))
			sb.WriteString("    static {\n")
			g.genCacheVar(ns, &sb, memberName, true, f.Type, "        ")
			sb.WriteString("    }\n\n")
		}
	}

	// readFrom()
	sb.WriteString("    @Override\n")
	sb.WriteString("    @SuppressWarnings(\"unchecked\")\n")
	sb.WriteString("    public void readFrom(TarsInputStream _is) {\n")
	for _, f := range s.Fields {
		if g.isStringMapType(f.Type) {
			if f.IsRequired {
				sb.WriteString(fmt.Sprintf("        this.%s = _is.readStringMap(%d, true);\n", f.Name, f.Tag))
			} else {
				sb.WriteString(fmt.Sprintf("        if (_is.skipToTag(%d)) {\n", f.Tag))
				sb.WriteString(fmt.Sprintf("            this.%s = _is.readStringMap(%d, false);\n", f.Name, f.Tag))
				sb.WriteString("        }\n")
			}
		} else if g.isMapType(f.Type) {
			if f.IsRequired {
				sb.WriteString(fmt.Sprintf("        this.%s = _is.readMap(cache_%s, %d, true);\n", f.Name, f.Name, f.Tag))
			} else {
				sb.WriteString(fmt.Sprintf("        if (_is.skipToTag(%d)) {\n", f.Tag))
				sb.WriteString(fmt.Sprintf("            this.%s = _is.readMap(cache_%s, %d, false);\n", f.Name, f.Name, f.Tag))
				sb.WriteString("        }\n")
			}
		} else if vt, ok := f.Type.(*ast.VectorType); ok {
			if g.isByteVector(vt) {
				sb.WriteString(fmt.Sprintf("        this.%s = _is.read(cache_%s, %d, %t);\n", f.Name, f.Name, f.Tag, f.IsRequired))
			} else {
				sb.WriteString(fmt.Sprintf("        this.%s = _is.readArray(cache_%s, %d, %t);\n", f.Name, f.Name, f.Tag, f.IsRequired))
			}
		} else if g.needsCacheVar(f.Type) {
			javaType := g.toJavaType(ns, f.Type)
			sb.WriteString(fmt.Sprintf("        this.%s = (%s) _is.read(cache_%s, %d, %t);\n", f.Name, javaType, f.Name, f.Tag, f.IsRequired))
		} else if g.isStringType(f.Type) {
			sb.WriteString(fmt.Sprintf("        this.%s = _is.read(this.%s, %d, %t);\n", f.Name, f.Name, f.Tag, f.IsRequired))
		} else {
			sb.WriteString(fmt.Sprintf("        this.%s = _is.read(this.%s, %d, %t);\n", f.Name, f.Name, f.Tag, f.IsRequired))
		}
	}
	sb.WriteString("    }\n\n")

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, s.Name+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) nextVarName() string {
	g.cacheCounter++
	return fmt.Sprintf("var_%d", g.cacheCounter)
}

func (g *Generator) needsCacheVar(t ast.Type) bool {
	if g.isStringType(t) || g.isEnum(t) || g.isStringMapType(t) {
		return false
	}
	return g.isCustomType(t) || g.isMapType(t) || g.isVectorType(t)
}

func (g *Generator) isStringMapType(t ast.Type) bool {
	if mt, ok := t.(*ast.MapType); ok {
		return g.isStringType(mt.KeyType) && g.isStringType(mt.ValueType)
	}
	return false
}

func (g *Generator) genCacheVar(ns *ast.Namespace, sb *strings.Builder, memberName string, hasDeclare bool, t ast.Type, indent string) {
	if g.isStringType(t) {
		if hasDeclare {
			sb.WriteString(fmt.Sprintf("%s%s = \"\";\n", indent, memberName))
		} else {
			sb.WriteString(fmt.Sprintf("%sString %s = \"\";\n", indent, memberName))
		}
		return
	}

	switch v := t.(type) {
	case *ast.CustomType:
		if g.isEnum(t) {
			if hasDeclare {
				sb.WriteString(fmt.Sprintf("%s%s = 0;\n", indent, memberName))
			} else {
				sb.WriteString(fmt.Sprintf("%sint %s = 0;\n", indent, memberName))
			}
		} else {
			javaType := g.toJavaType(ns, t)
			if hasDeclare {
				sb.WriteString(fmt.Sprintf("%s%s = new %s();\n", indent, memberName, javaType))
			} else {
				sb.WriteString(fmt.Sprintf("%s%s %s = new %s();\n", indent, javaType, memberName, javaType))
			}
		}
	case *ast.MapType:
		keyType := g.toJavaBoxedType(ns, v.KeyType)
		valueType := g.toJavaBoxedType(ns, v.ValueType)
		if hasDeclare {
			sb.WriteString(fmt.Sprintf("%s%s = new java.util.HashMap<%s, %s>();\n", indent, memberName, keyType, valueType))
		} else {
			sb.WriteString(fmt.Sprintf("%sjava.util.Map<%s, %s> %s = new java.util.HashMap<%s, %s>();\n", indent, keyType, valueType, memberName, keyType, valueType))
		}
		varKey := g.nextVarName()
		varVal := g.nextVarName()
		g.genCacheVar(ns, sb, varKey, false, v.KeyType, indent)
		g.genCacheVar(ns, sb, varVal, false, v.ValueType, indent)
		sb.WriteString(fmt.Sprintf("%s%s.put(%s, %s);\n", indent, memberName, varKey, varVal))
	case *ast.VectorType:
		if g.isByteVector(v) {
			if hasDeclare {
				sb.WriteString(fmt.Sprintf("%s%s = new byte[1];\n", indent, memberName))
			} else {
				sb.WriteString(fmt.Sprintf("%sbyte[] %s = new byte[1];\n", indent, memberName))
			}
			varElem := g.nextVarName()
			sb.WriteString(fmt.Sprintf("%sbyte %s = (byte)0;\n", indent, varElem))
			sb.WriteString(fmt.Sprintf("%s%s[0] = %s;\n", indent, memberName, varElem))
		} else {
			elemType := g.toJavaBoxedType(ns, v.ElementType)
			if hasDeclare {
				sb.WriteString(fmt.Sprintf("%s%s = new java.util.ArrayList<%s>();\n", indent, memberName, elemType))
			} else {
				sb.WriteString(fmt.Sprintf("%sjava.util.List<%s> %s = new java.util.ArrayList<%s>();\n", indent, elemType, memberName, elemType))
			}
			varElem := g.nextVarName()
			g.genCacheVar(ns, sb, varElem, false, v.ElementType, indent)
			sb.WriteString(fmt.Sprintf("%s%s.add(%s);\n", indent, memberName, varElem))
		}
	case *ast.BuiltinType:
		defaultVal := g.getBuiltinDefault(v)
		if hasDeclare {
			sb.WriteString(fmt.Sprintf("%s%s = %s;\n", indent, memberName, defaultVal))
		} else {
			sb.WriteString(fmt.Sprintf("%s%s %s = %s;\n", indent, g.toJavaType(ns, t), memberName, defaultVal))
		}
	}
}

func (g *Generator) generateEnumFile(ns *ast.Namespace, e *ast.Enum) error {
	var sb strings.Builder

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	sb.WriteString(fmt.Sprintf("public enum %s {\n\n", e.Name))

	for i, m := range e.Members {
		if i < len(e.Members)-1 {
			sb.WriteString(fmt.Sprintf("    %s(%d),\n", m.Name, m.Value))
		} else {
			sb.WriteString(fmt.Sprintf("    %s(%d);\n", m.Name, m.Value))
		}
	}

	sb.WriteString("\n")
	sb.WriteString("    private final int value;\n\n")
	sb.WriteString(fmt.Sprintf("    private %s(int value) {\n", e.Name))
	sb.WriteString("        this.value = value;\n")
	sb.WriteString("    }\n\n")
	sb.WriteString("    public int value() {\n")
	sb.WriteString("        return this.value;\n")
	sb.WriteString("    }\n\n")

	// toString
	sb.WriteString("    @Override\n")
	sb.WriteString("    public String toString() {\n")
	sb.WriteString("        return this.name() + \":\" + this.value;\n")
	sb.WriteString("    }\n\n")

	// convert method
	sb.WriteString(fmt.Sprintf("    public static %s convert(int value) {\n", e.Name))
	sb.WriteString(fmt.Sprintf("        for (%s v : values()) {\n", e.Name))
	sb.WriteString("            if (v.value() == value) {\n")
	sb.WriteString("                return v;\n")
	sb.WriteString("            }\n")
	sb.WriteString("        }\n")
	sb.WriteString("        return null;\n")
	sb.WriteString("    }\n")

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, e.Name+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) generatePrxFile(ns *ast.Namespace, iface *ast.Interface) error {
	var sb strings.Builder

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	prxClass := iface.Name + "Prx"
	proxyImplClass := prxClass + "Proxy"

	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	// Imports (ONLY from tars-common-api + JDK)
	sb.WriteString("import com.qq.tars.protocol.annotation.*;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.annotation.*;\n")
	sb.WriteString("import com.qq.tars.common.support.Holder;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;\n")
	sb.WriteString("import java.util.concurrent.CompletableFuture;\n\n")

	sb.WriteString("@Servant\n")
	sb.WriteString(fmt.Sprintf("public interface %s {\n\n", prxClass))

	sb.WriteString(fmt.Sprintf("    TarsProxyDescriptor<%s> PROXY =\n", prxClass))
	sb.WriteString(fmt.Sprintf("            TarsProxyDescriptor.of(%s.class, %s::new);\n\n", prxClass, proxyImplClass))

	for _, op := range iface.Operations {
		returnType := "void"
		boxedReturnType := "Void"
		if !g.isVoidType(op.ReturnType) {
			returnType = g.toJavaType(ns, op.ReturnType)
			boxedReturnType = g.toJavaBoxedType(ns, op.ReturnType)
		}

		syncCtxParam := "ctx"
		if hasParamName(op.Params, "ctx", true) {
			syncCtxParam = "_tars_ctx"
		}
		asyncCbParam := "callback"
		if hasParamName(op.Params, "callback", false) {
			asyncCbParam = "_tars_callback"
		}
		asyncCtxParam := "ctx"
		if hasParamName(op.Params, "ctx", false) {
			asyncCtxParam = "_tars_ctx"
		}

		// 1. Sync method without context
		sb.WriteString(fmt.Sprintf("    %s %s(%s);\n\n", returnType, op.Name, g.operationParams(ns, op.Params, nil, true)))

		// 2. Sync method with context
		sb.WriteString(fmt.Sprintf("    %s %s(%s);\n\n", returnType, op.Name,
			g.operationParams(ns, op.Params, []string{"@TarsContext java.util.Map<String, String> " + syncCtxParam}, true)))

		// 3. Async method without context
		sb.WriteString(fmt.Sprintf("    void async_%s(%s);\n\n", op.Name,
			g.operationParamsWithPrefix(ns, []string{"@TarsCallback " + prxClass + "Callback " + asyncCbParam}, op.Params, nil, false)))

		// 4. Async method with context
		sb.WriteString(fmt.Sprintf("    void async_%s(%s);\n\n", op.Name,
			g.operationParamsWithPrefix(ns, []string{"@TarsCallback " + prxClass + "Callback " + asyncCbParam}, op.Params,
				[]string{"@TarsContext java.util.Map<String, String> " + asyncCtxParam}, false)))

		// 5. Promise method without context
		sb.WriteString(fmt.Sprintf("    CompletableFuture<%s> promise_%s(%s);\n\n", boxedReturnType, op.Name,
			g.operationParams(ns, op.Params, nil, true)))

		// 6. Promise method with context
		sb.WriteString(fmt.Sprintf("    CompletableFuture<%s> promise_%s(%s);\n\n", boxedReturnType, op.Name,
			g.operationParams(ns, op.Params, []string{"@TarsContext java.util.Map<String, String> " + syncCtxParam}, true)))
	}

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, prxClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

type rpcCacheEntry struct {
	name string
	typ  ast.Type
}

func (g *Generator) generatePrxProxyFile(ns *ast.Namespace, iface *ast.Interface) error {
	var sb strings.Builder
	g.cacheCounter = 0

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	prxClass := iface.Name + "Prx"
	proxyClass := prxClass + "Proxy"
	callbackClass := prxClass + "Callback"

	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	// Imports (ONLY from tars-common-api + JDK)
	sb.WriteString("import com.qq.tars.common.support.Holder;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.TarsInputStream;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.TarsOutputStream;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.AbstractTarsProxy;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsBodyReader;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;\n")
	sb.WriteString("import java.util.concurrent.CompletableFuture;\n\n")

	sb.WriteString(fmt.Sprintf("public final class %s extends AbstractTarsProxy implements %s {\n\n", proxyClass, prxClass))

	// Collect static cache vars for complex return types & out params
	var caches []rpcCacheEntry
	for opIdx, op := range iface.Operations {
		if !g.isVoidType(op.ReturnType) && g.needsRpcCacheVar(op.ReturnType) {
			caches = append(caches, rpcCacheEntry{
				name: fmt.Sprintf("_tars_cache_%d_r", opIdx),
				typ:  op.ReturnType,
			})
		}
		for pIdx, p := range op.Params {
			if p.IsOut && g.needsRpcCacheVar(p.Type) {
				caches = append(caches, rpcCacheEntry{
					name: fmt.Sprintf("_tars_cache_%d_p%d", opIdx, pIdx+1),
					typ:  p.Type,
				})
			}
		}
	}

	if len(caches) > 0 {
		for _, c := range caches {
			sb.WriteString(fmt.Sprintf("    private static final %s %s;\n", g.toJavaType(ns, c.typ), c.name))
		}
		sb.WriteString("\n    static {\n")
		for _, c := range caches {
			g.genCacheVar(ns, &sb, c.name, true, c.typ, "        ")
		}
		sb.WriteString("    }\n\n")
	}

	// Constructor
	sb.WriteString(fmt.Sprintf("    public %s(TarsProxyInvoker invoker) {\n", proxyClass))
	sb.WriteString("        super(invoker);\n")
	sb.WriteString("    }\n\n")

	// Generate all 6 overloads per operation
	for opIdx, op := range iface.Operations {
		isVoid := g.isVoidType(op.ReturnType)
		returnType := "void"
		boxedReturnType := "Void"
		if !isVoid {
			returnType = g.toJavaType(ns, op.ReturnType)
			boxedReturnType = g.toJavaBoxedType(ns, op.ReturnType)
		}

		syncParamDecls := g.proxyParamDecls(ns, op.Params, true)
		syncArgNames := g.proxyArgNames(op.Params, true)
		asyncParamDecls := g.proxyParamDecls(ns, op.Params, false)
		asyncArgNames := g.proxyArgNames(op.Params, false)

		syncCtxExpr := g.proxyCtxExpr(op, true)
		asyncCtxExpr := g.proxyCtxExpr(op, false)

		// 1. Sync without context
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public %s %s(%s) {\n", returnType, op.Name, strings.Join(syncParamDecls, ", ")))
		delegateArgs := append(append([]string(nil), syncArgNames...), "null")
		if isVoid {
			sb.WriteString(fmt.Sprintf("        %s(%s);\n", op.Name, strings.Join(delegateArgs, ", ")))
		} else {
			sb.WriteString(fmt.Sprintf("        return %s(%s);\n", op.Name, strings.Join(delegateArgs, ", ")))
		}
		sb.WriteString("    }\n\n")

		// 2. Sync with context
		syncWithCtxDecls := append(append([]string(nil), syncParamDecls...), "java.util.Map<String, String> _tars_ctx")
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public %s %s(%s) {\n", returnType, op.Name, strings.Join(syncWithCtxDecls, ", ")))
		writerExpr := g.emitProxyWriter(&sb, op, true, "        ")
		readerExpr := g.emitProxyReader(&sb, ns, op, opIdx, boxedReturnType, "        ")
		if isVoid {
			sb.WriteString(fmt.Sprintf("        this.invoker.<Void>invokeSync(%q, %s, %s, %s);\n", op.Name, writerExpr, readerExpr, syncCtxExpr))
		} else if unboxMethod, defaultVal, isPrim := g.primitiveUnboxInfo(op.ReturnType); isPrim {
			sb.WriteString(fmt.Sprintf("        %s _tars_res = this.invoker.<%s>invokeSync(%q, %s, %s, %s);\n",
				boxedReturnType, boxedReturnType, op.Name, writerExpr, readerExpr, syncCtxExpr))
			sb.WriteString(fmt.Sprintf("        return _tars_res != null ? _tars_res.%s() : %s;\n", unboxMethod, defaultVal))
		} else {
			sb.WriteString(fmt.Sprintf("        return this.invoker.<%s>invokeSync(%q, %s, %s, %s);\n",
				boxedReturnType, op.Name, writerExpr, readerExpr, syncCtxExpr))
		}
		sb.WriteString("    }\n\n")

		// 3. Async without context
		asyncDeclsNoCtx := append([]string{callbackClass + " _tars_cb"}, asyncParamDecls...)
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public void async_%s(%s) {\n", op.Name, strings.Join(asyncDeclsNoCtx, ", ")))
		asyncDelegateArgs := append([]string{"_tars_cb"}, asyncArgNames...)
		asyncDelegateArgs = append(asyncDelegateArgs, "null")
		sb.WriteString(fmt.Sprintf("        async_%s(%s);\n", op.Name, strings.Join(asyncDelegateArgs, ", ")))
		sb.WriteString("    }\n\n")

		// 4. Async with context
		asyncDeclsWithCtx := append(append([]string(nil), asyncDeclsNoCtx...), "java.util.Map<String, String> _tars_ctx")
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public void async_%s(%s) {\n", op.Name, strings.Join(asyncDeclsWithCtx, ", ")))
		asyncWriterExpr := g.emitProxyWriter(&sb, op, false, "        ")
		sb.WriteString("        java.util.function.Consumer<TarsInputStream> _tars_onSuccess = _tars_cb == null ? null : (_tars_is -> {\n")
		var cbCallArgs []string
		if !isVoid {
			retCache := fmt.Sprintf("_tars_cache_%d_r", opIdx)
			sb.WriteString(fmt.Sprintf("            %s _tars_ret = %s;\n",
				returnType, g.genStreamReadExpr("_tars_is", ns, op.ReturnType, retCache, 0, false)))
			cbCallArgs = append(cbCallArgs, "_tars_ret")
		}
		for pIdx, p := range op.Params {
			if p.IsOut {
				tag := pIdx + 1
				paramCache := fmt.Sprintf("_tars_cache_%d_p%d", opIdx, tag)
				outVar := fmt.Sprintf("_tars_o%d", tag)
				sb.WriteString(fmt.Sprintf("            %s %s = %s;\n",
					g.toJavaType(ns, p.Type), outVar, g.genStreamReadExpr("_tars_is", ns, p.Type, paramCache, tag, false)))
				cbCallArgs = append(cbCallArgs, outVar)
			}
		}
		sb.WriteString(fmt.Sprintf("            _tars_cb.callback_%s(%s);\n", op.Name, strings.Join(cbCallArgs, ", ")))
		sb.WriteString("        });\n")
		sb.WriteString(fmt.Sprintf("        this.invoker.invokeAsync(%q, %s, _tars_cb, _tars_onSuccess, %s);\n",
			op.Name, asyncWriterExpr, asyncCtxExpr))
		sb.WriteString("    }\n\n")

		// 5. Promise without context
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public CompletableFuture<%s> promise_%s(%s) {\n",
			boxedReturnType, op.Name, strings.Join(syncParamDecls, ", ")))
		sb.WriteString(fmt.Sprintf("        return promise_%s(%s);\n", op.Name, strings.Join(delegateArgs, ", ")))
		sb.WriteString("    }\n\n")

		// 6. Promise with context
		sb.WriteString("    @Override\n")
		sb.WriteString(fmt.Sprintf("    public CompletableFuture<%s> promise_%s(%s) {\n",
			boxedReturnType, op.Name, strings.Join(syncWithCtxDecls, ", ")))
		pWriterExpr := g.emitProxyWriter(&sb, op, true, "        ")
		pReaderExpr := g.emitProxyReader(&sb, ns, op, opIdx, boxedReturnType, "        ")
		sb.WriteString(fmt.Sprintf("        return this.invoker.<%s>invokePromise(%q, %s, %s, %s);\n",
			boxedReturnType, op.Name, pWriterExpr, pReaderExpr, syncCtxExpr))
		sb.WriteString("    }\n\n")
	}

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, proxyClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) proxyParamDecls(ns *ast.Namespace, params []*ast.ParamDecl, includeOut bool) []string {
	var decls []string
	for pIdx, p := range params {
		if !includeOut && p.IsOut {
			continue
		}
		varName := fmt.Sprintf("_tars_p%d", pIdx+1)
		if p.IsOut {
			decls = append(decls, fmt.Sprintf("Holder<%s> %s", g.toJavaBoxedType(ns, p.Type), varName))
		} else {
			decls = append(decls, fmt.Sprintf("%s %s", g.toJavaType(ns, p.Type), varName))
		}
	}
	return decls
}

func (g *Generator) proxyArgNames(params []*ast.ParamDecl, includeOut bool) []string {
	var names []string
	for pIdx, p := range params {
		if !includeOut && p.IsOut {
			continue
		}
		names = append(names, fmt.Sprintf("_tars_p%d", pIdx+1))
	}
	return names
}

func (g *Generator) proxyCtxExpr(op *ast.Operation, includeOut bool) string {
	for pIdx, p := range op.Params {
		if !p.IsRouteKey {
			continue
		}
		if p.IsOut {
			if !includeOut {
				continue
			}
			v := fmt.Sprintf("_tars_p%d", pIdx+1)
			return fmt.Sprintf("withRouteKey(_tars_ctx, %s != null ? %s.value : null)", v, v)
		}
		return fmt.Sprintf("withRouteKey(_tars_ctx, _tars_p%d)", pIdx+1)
	}
	return "_tars_ctx"
}

func (g *Generator) emitProxyWriter(sb *strings.Builder, op *ast.Operation, includeOut bool, indent string) string {
	hasWrite := false
	for _, p := range op.Params {
		if includeOut || !p.IsOut {
			hasWrite = true
			break
		}
	}
	if !hasWrite {
		return "null"
	}
	sb.WriteString(fmt.Sprintf("%sTarsBodyWriter _tars_writer = _tars_os -> {\n", indent))
	for pIdx, p := range op.Params {
		if !includeOut && p.IsOut {
			continue
		}
		tag := pIdx + 1
		varName := fmt.Sprintf("_tars_p%d", tag)
		if p.IsOut {
			sb.WriteString(fmt.Sprintf("%s    if (%s != null && %s.value != null) {\n", indent, varName, varName))
			sb.WriteString(fmt.Sprintf("%s        _tars_os.write(%s.value, %d);\n", indent, varName, tag))
			sb.WriteString(fmt.Sprintf("%s    }\n", indent))
		} else {
			g.writeStreamStmt(sb, "_tars_os", varName, p.Type, tag, indent+"    ")
		}
	}
	sb.WriteString(fmt.Sprintf("%s};\n", indent))
	return "_tars_writer"
}

func (g *Generator) emitProxyReader(sb *strings.Builder, ns *ast.Namespace, op *ast.Operation, opIdx int, boxedReturnType string, indent string) string {
	isVoid := g.isVoidType(op.ReturnType)
	hasOut := opHasOutParams(op)
	if isVoid && !hasOut {
		return "null"
	}
	sb.WriteString(fmt.Sprintf("%sTarsBodyReader<%s> _tars_reader = _tars_is -> {\n", indent, boxedReturnType))
	if !isVoid {
		retCache := fmt.Sprintf("_tars_cache_%d_r", opIdx)
		sb.WriteString(fmt.Sprintf("%s    %s _tars_ret = %s;\n",
			indent, g.toJavaType(ns, op.ReturnType), g.genStreamReadExpr("_tars_is", ns, op.ReturnType, retCache, 0, false)))
	}
	for pIdx, p := range op.Params {
		if !p.IsOut {
			continue
		}
		tag := pIdx + 1
		varName := fmt.Sprintf("_tars_p%d", tag)
		paramCache := fmt.Sprintf("_tars_cache_%d_p%d", opIdx, tag)
		sb.WriteString(fmt.Sprintf("%s    if (%s != null) {\n", indent, varName))
		sb.WriteString(fmt.Sprintf("%s        %s.value = %s;\n",
			indent, varName, g.genStreamReadExpr("_tars_is", ns, p.Type, paramCache, tag, false)))
		sb.WriteString(fmt.Sprintf("%s    }\n", indent))
	}
	if !isVoid {
		sb.WriteString(fmt.Sprintf("%s    return _tars_ret;\n", indent))
	} else {
		sb.WriteString(fmt.Sprintf("%s    return null;\n", indent))
	}
	sb.WriteString(fmt.Sprintf("%s};\n", indent))
	return "_tars_reader"
}

func (g *Generator) generatePrxCallbackFile(ns *ast.Namespace, iface *ast.Interface) error {
	var sb strings.Builder

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	callbackClass := iface.Name + "PrxCallback"

	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	sb.WriteString("import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;\n\n")

	sb.WriteString(fmt.Sprintf("public abstract class %s extends TarsAbstractCallback {\n\n", callbackClass))

	for _, op := range iface.Operations {
		returnType := g.toJavaType(ns, op.ReturnType)
		params := g.callbackParams(ns, op)

		if g.isVoidType(op.ReturnType) || returnType == "void" || returnType == "Void" {
			sb.WriteString(fmt.Sprintf("    public abstract void callback_%s(%s);\n\n", op.Name, params))
		} else {
			retParamName := "ret"
			for _, p := range op.Params {
				if p.IsOut && p.Name == "ret" {
					retParamName = "_tars_ret"
					break
				}
			}
			if params == "" {
				sb.WriteString(fmt.Sprintf("    public abstract void callback_%s(%s %s);\n\n", op.Name, returnType, retParamName))
			} else {
				sb.WriteString(fmt.Sprintf("    public abstract void callback_%s(%s %s, %s);\n\n", op.Name, returnType, retParamName, params))
			}
		}
	}

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, callbackClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) generateServantFile(ns *ast.Namespace, iface *ast.Interface) error {
	var sb strings.Builder

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	servantClass := iface.Name + "Servant"
	dispatcherClass := servantClass + "Dispatcher"

	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	// Imports (ONLY from tars-common-api + JDK)
	sb.WriteString("import com.qq.tars.protocol.annotation.*;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.annotation.*;\n")
	sb.WriteString("import com.qq.tars.common.support.Holder;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;\n\n")

	sb.WriteString("@Servant\n")
	sb.WriteString(fmt.Sprintf("public interface %s extends TarsDispatchableServant {\n\n", servantClass))

	sb.WriteString("    @Override\n")
	sb.WriteString(fmt.Sprintf("    default TarsServantDispatcher<%s> _tarsDispatcher() {\n", servantClass))
	sb.WriteString(fmt.Sprintf("        return new %s(this);\n", dispatcherClass))
	sb.WriteString("    }\n\n")

	sb.WriteString("    @Override\n")
	sb.WriteString(fmt.Sprintf("    default TarsServantDispatcher<%s> _tarsDispatcher(Object target) {\n", servantClass))
	sb.WriteString(fmt.Sprintf("        return new %s((%s) target);\n", dispatcherClass, servantClass))
	sb.WriteString("    }\n\n")

	for _, op := range iface.Operations {
		returnType := "void"
		if !g.isVoidType(op.ReturnType) {
			returnType = g.toJavaType(ns, op.ReturnType)
		}

		sb.WriteString(fmt.Sprintf("    %s %s(%s);\n\n", returnType, op.Name, g.operationParams(ns, op.Params, nil, true)))
	}

	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, servantClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) generateServantDispatcherFile(ns *ast.Namespace, iface *ast.Interface) error {
	var sb strings.Builder
	g.cacheCounter = 0

	g.printHead(&sb)

	packageName := g.getPackageName(ns)
	servantClass := iface.Name + "Servant"
	dispatcherClass := servantClass + "Dispatcher"

	sb.WriteString(fmt.Sprintf("package %s;\n\n", packageName))

	// Imports (ONLY from tars-common-api + JDK)
	sb.WriteString("import com.qq.tars.common.support.Holder;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.TarsInputStream;\n")
	sb.WriteString("import com.qq.tars.protocol.tars.TarsOutputStream;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsServantRequest;\n")
	sb.WriteString("import com.qq.tars.rpc.protocol.tars.TarsServantResponse;\n")
	sb.WriteString("import java.nio.charset.Charset;\n\n")

	sb.WriteString(fmt.Sprintf("public final class %s implements TarsServantDispatcher<%s> {\n\n", dispatcherClass, servantClass))

	sb.WriteString("    private static final byte[] _TARS_EMPTY_BYTES = new byte[0];\n\n")
	sb.WriteString(fmt.Sprintf("    private final %s _tars_impl;\n\n", servantClass))

	// Collect static cache vars for complex parameter types across all operations
	var caches []rpcCacheEntry
	for opIdx, op := range iface.Operations {
		for pIdx, p := range op.Params {
			if g.needsRpcCacheVar(p.Type) {
				caches = append(caches, rpcCacheEntry{
					name: fmt.Sprintf("_tars_cache_%d_p%d", opIdx, pIdx+1),
					typ:  p.Type,
				})
			}
		}
	}

	if len(caches) > 0 {
		for _, c := range caches {
			sb.WriteString(fmt.Sprintf("    private static final %s %s;\n", g.toJavaType(ns, c.typ), c.name))
		}
		sb.WriteString("\n    static {\n")
		for _, c := range caches {
			g.genCacheVar(ns, &sb, c.name, true, c.typ, "        ")
		}
		sb.WriteString("    }\n\n")
	}

	// Constructor
	sb.WriteString(fmt.Sprintf("    public %s(%s impl) {\n", dispatcherClass, servantClass))
	sb.WriteString("        this._tars_impl = impl;\n")
	sb.WriteString("    }\n\n")

	// apiClass()
	sb.WriteString("    @Override\n")
	sb.WriteString(fmt.Sprintf("    public Class<%s> apiClass() {\n", servantClass))
	sb.WriteString(fmt.Sprintf("        return %s.class;\n", servantClass))
	sb.WriteString("    }\n\n")

	// servantImpl()
	sb.WriteString("    @Override\n")
	sb.WriteString(fmt.Sprintf("    public %s servantImpl() {\n", servantClass))
	sb.WriteString("        return this._tars_impl;\n")
	sb.WriteString("    }\n\n")

	// dispatch()
	sb.WriteString("    @Override\n")
	sb.WriteString("    @SuppressWarnings(\"unchecked\")\n")
	sb.WriteString("    public TarsBodyWriter dispatch(\n")
	sb.WriteString("            TarsServantRequest _tars_req,\n")
	sb.WriteString("            TarsInputStream _tars_is,\n")
	sb.WriteString("            TarsServantResponse _tars_resp,\n")
	sb.WriteString("            Charset _tars_charset) throws Throwable {\n")
	sb.WriteString("        if (_tars_is != null && _tars_charset != null) {\n")
	sb.WriteString("            _tars_is.setServerEncoding(_tars_charset);\n")
	sb.WriteString("        }\n")
	sb.WriteString("        String _tars_func = _tars_req.getFunctionName();\n")
	sb.WriteString("        if (_tars_func == null) {\n")
	sb.WriteString("            return TarsServantDispatcher.NO_FUNC;\n")
	sb.WriteString("        }\n")
	sb.WriteString("        switch (_tars_func) {\n")

	for opIdx, op := range iface.Operations {
		isVoid := g.isVoidType(op.ReturnType)
		hasOut := opHasOutParams(op)

		sb.WriteString(fmt.Sprintf("            case %q: {\n", op.Name))

		if len(op.Params) > 0 {
			sb.WriteString("                if (_tars_is == null) {\n")
			sb.WriteString("                    _tars_is = new TarsInputStream(_TARS_EMPTY_BYTES);\n")
			sb.WriteString("                    if (_tars_charset != null) {\n")
			sb.WriteString("                        _tars_is.setServerEncoding(_tars_charset);\n")
			sb.WriteString("                    }\n")
			sb.WriteString("                }\n")
		}

		var callArgs []string
		for pIdx, p := range op.Params {
			tag := pIdx + 1
			varName := fmt.Sprintf("_tars_p%d", tag)
			cacheName := fmt.Sprintf("_tars_cache_%d_p%d", opIdx, tag)
			readExpr := g.genStreamReadExpr("_tars_is", ns, p.Type, cacheName, tag, false)

			if p.IsOut {
				boxedType := g.toJavaBoxedType(ns, p.Type)
				sb.WriteString(fmt.Sprintf("                final Holder<%s> %s = new Holder<%s>(%s);\n",
					boxedType, varName, boxedType, readExpr))
			} else {
				javaType := g.toJavaType(ns, p.Type)
				sb.WriteString(fmt.Sprintf("                %s %s = %s;\n", javaType, varName, readExpr))
			}
			callArgs = append(callArgs, varName)
		}

		if isVoid {
			sb.WriteString(fmt.Sprintf("                this._tars_impl.%s(%s);\n", op.Name, strings.Join(callArgs, ", ")))
		} else {
			retJavaType := g.toJavaType(ns, op.ReturnType)
			sb.WriteString(fmt.Sprintf("                final %s _tars_ret = this._tars_impl.%s(%s);\n",
				retJavaType, op.Name, strings.Join(callArgs, ", ")))
		}

		sb.WriteString("                if (_tars_resp != null && _tars_resp.isAsyncMode()) {\n")
		sb.WriteString("                    return null;\n")
		sb.WriteString("                }\n")

		if isVoid && !hasOut {
			sb.WriteString("                return null;\n")
		} else {
			sb.WriteString("                return _tars_os -> {\n")
			if !isVoid {
				g.writeStreamStmt(&sb, "_tars_os", "_tars_ret", op.ReturnType, 0, "                    ")
			}
			for pIdx, p := range op.Params {
				if p.IsOut {
					tag := pIdx + 1
					varName := fmt.Sprintf("_tars_p%d", tag)
					sb.WriteString(fmt.Sprintf("                    if (%s.value != null) {\n", varName))
					sb.WriteString(fmt.Sprintf("                        _tars_os.write(%s.value, %d);\n", varName, tag))
					sb.WriteString("                    }\n")
				}
			}
			sb.WriteString("                };\n")
		}

		sb.WriteString("            }\n")
	}

	sb.WriteString("            default:\n")
	sb.WriteString("                return TarsServantDispatcher.NO_FUNC;\n")
	sb.WriteString("        }\n")
	sb.WriteString("    }\n")
	sb.WriteString("}\n")

	dir := filepath.Join(g.baseDir, strings.ReplaceAll(packageName, ".", "/"))
	if err := os.MkdirAll(dir, 0755); err != nil {
		return err
	}

	filePath := filepath.Join(dir, dispatcherClass+".java")
	return os.WriteFile(filePath, []byte(sb.String()), 0644)
}

func (g *Generator) operationParams(ns *ast.Namespace, params []*ast.ParamDecl, afterParams []string, isSync bool) string {
	return g.operationParamsWithPrefix(ns, nil, params, afterParams, isSync)
}

func (g *Generator) operationParamsWithPrefix(ns *ast.Namespace, beforeParams []string, params []*ast.ParamDecl, afterParams []string, isSync bool) string {
	var parts []string

	parts = append(parts, beforeParams...)

	for _, p := range params {
		if !isSync && p.IsOut {
			continue
		}

		javaType := g.toJavaType(ns, p.Type)
		annotation := ""

		if p.IsOut {
			annotation = fmt.Sprintf("@TarsHolder(name=\"%s\") ", p.Name)
			javaType = fmt.Sprintf("Holder<%s>", g.toJavaBoxedType(ns, p.Type))
		} else {
			annotation = fmt.Sprintf("@TarsMethodParameter(name=\"%s\") ", p.Name)
			if p.IsRouteKey {
				annotation = "@TarsRouteKey " + annotation
			}
		}

		parts = append(parts, fmt.Sprintf("%s%s %s", annotation, javaType, p.Name))
	}

	parts = append(parts, afterParams...)

	return strings.Join(parts, ", ")
}

func (g *Generator) callbackParams(ns *ast.Namespace, op *ast.Operation) string {
	var parts []string

	for _, p := range op.Params {
		if p.IsOut {
			javaType := g.toJavaType(ns, p.Type)
			parts = append(parts, fmt.Sprintf("%s %s", javaType, p.Name))
		}
	}

	return strings.Join(parts, ", ")
}

func (g *Generator) toJavaType(ns *ast.Namespace, t ast.Type) string {
	if g.isStringType(t) {
		return "String"
	}
	switch v := t.(type) {
	case *ast.BuiltinType:
		switch v.Kind {
		case ast.KindVoid:
			return "void"
		case ast.KindBool:
			return "boolean"
		case ast.KindByte:
			if v.IsUnsigned {
				return "short"
			}
			return "byte"
		case ast.KindShort:
			// parser.go already promotes `unsigned byte` -> KindShort
			return "short"
		case ast.KindInt:
			// parser.go already promotes `unsigned short` -> KindInt
			return "int"
		case ast.KindLong:
			// parser.go already promotes `unsigned int` -> KindLong
			return "long"
		case ast.KindFloat:
			return "float"
		case ast.KindDouble:
			return "double"
		case ast.KindString:
			return "String"
		}
	case *ast.VectorType:
		if g.isByteVector(v) {
			return "byte[]"
		}
		return fmt.Sprintf("java.util.List<%s>", g.toJavaBoxedType(ns, v.ElementType))
	case *ast.MapType:
		return fmt.Sprintf("java.util.Map<%s, %s>", g.toJavaBoxedType(ns, v.KeyType), g.toJavaBoxedType(ns, v.ValueType))
	case *ast.CustomType:
		if g.isEnum(t) {
			return "int"
		}
		if v.Namespace != "" && (ns == nil || !strings.EqualFold(v.Namespace, ns.Name)) {
			return g.getPackageNameByName(v.Namespace) + "." + v.TypeName_
		}
		return v.TypeName_
	}
	return "Object"
}

func (g *Generator) toJavaBoxedType(ns *ast.Namespace, t ast.Type) string {
	if g.isStringType(t) {
		return "String"
	}
	switch v := t.(type) {
	case *ast.BuiltinType:
		switch v.Kind {
		case ast.KindVoid:
			return "Void"
		case ast.KindBool:
			return "Boolean"
		case ast.KindByte:
			if v.IsUnsigned {
				return "Short"
			}
			return "Byte"
		case ast.KindShort:
			return "Short"
		case ast.KindInt:
			return "Integer"
		case ast.KindLong:
			return "Long"
		case ast.KindFloat:
			return "Float"
		case ast.KindDouble:
			return "Double"
		case ast.KindString:
			return "String"
		}
	case *ast.CustomType:
		if g.isEnum(t) {
			return "Integer"
		}
	}
	return g.toJavaType(ns, t)
}

func (g *Generator) getBuiltinDefault(bt *ast.BuiltinType) string {
	switch bt.Kind {
	case ast.KindBool:
		return "false"
	case ast.KindString:
		return "\"\""
	case ast.KindByte:
		if bt.IsUnsigned {
			return "(short)0"
		}
		return "(byte)0"
	case ast.KindShort:
		return "(short)0"
	case ast.KindInt:
		return "0"
	case ast.KindLong:
		return "0L"
	case ast.KindFloat:
		return "0F"
	case ast.KindDouble:
		return "0D"
	}
	return "null"
}

func (g *Generator) formatLiteralValue(ns *ast.Namespace, t ast.Type, value string) string {
	if g.isStringType(t) {
		if len(value) >= 2 && value[0] == '"' && value[len(value)-1] == '"' {
			return strconv.Quote(value[1 : len(value)-1])
		}
		return strconv.Quote(value)
	}
	if g.isEnum(t) {
		// Numeric literal?
		if _, err := strconv.ParseInt(value, 0, 64); err == nil {
			return value
		}
		// Enum member reference, e.g. "OK" or "OtherNs::OK"
		return g.resolveEnumDefault(ns, t, value)
	}
	if bt, ok := t.(*ast.BuiltinType); ok {
		switch bt.Kind {
		case ast.KindByte:
			if bt.IsUnsigned {
				return fmt.Sprintf("(short)%s", value)
			}
			return fmt.Sprintf("(byte)%s", value)
		case ast.KindShort:
			return fmt.Sprintf("(short)%s", value)
		case ast.KindLong:
			if !strings.HasSuffix(value, "L") && !strings.HasSuffix(value, "l") {
				return value + "L"
			}
		case ast.KindFloat:
			if !strings.HasSuffix(value, "F") && !strings.HasSuffix(value, "f") {
				return value + "F"
			}
		case ast.KindDouble:
			if !strings.HasSuffix(value, "D") && !strings.HasSuffix(value, "d") {
				return value + "D"
			}
		}
	}
	return value
}

func (g *Generator) resolveEnumDefault(ns *ast.Namespace, t ast.Type, rawValue string) string {
	memberName := rawValue
	memberNs := ""
	if idx := strings.LastIndex(rawValue, "::"); idx >= 0 {
		memberNs = rawValue[:idx]
		memberName = rawValue[idx+2:]
	}

	if ct, ok := t.(*ast.CustomType); ok {
		enumClass := ct.TypeName_
		enumNs := ct.Namespace
		if enumNs == "" && memberNs != "" {
			enumNs = memberNs
		}
		if enumNs != "" && (ns == nil || !strings.EqualFold(enumNs, ns.Name)) {
			return fmt.Sprintf("%s.%s.%s.value()", g.getPackageNameByName(enumNs), enumClass, memberName)
		}
		return fmt.Sprintf("%s.%s.value()", enumClass, memberName)
	}
	return rawValue
}

func (g *Generator) getJavaDefault(ns *ast.Namespace, f *ast.Field) string {
	if f.HasDefault && f.DefaultValue != "" {
		return g.formatLiteralValue(ns, f.Type, f.DefaultValue)
	}
	return g.getJavaTypeDefault(f.Type)
}

func (g *Generator) getJavaTypeDefault(t ast.Type) string {
	if g.isStringType(t) {
		return "\"\""
	}
	switch v := t.(type) {
	case *ast.BuiltinType:
		return g.getBuiltinDefault(v)
	case *ast.VectorType, *ast.MapType:
		return "null"
	case *ast.CustomType:
		if g.isEnum(t) {
			return "0"
		}
		return "null"
	}
	return "null"
}

func (g *Generator) typeCanBeNull(t ast.Type) bool {
	if g.isStringType(t) {
		return true
	}
	if _, ok := t.(*ast.CustomType); ok {
		return !g.isEnum(t)
	}
	if bt, ok := t.(*ast.BuiltinType); ok {
		return bt.Kind == ast.KindString
	}
	return true
}

func (g *Generator) isStringType(t ast.Type) bool {
	if bt, ok := t.(*ast.BuiltinType); ok && bt.Kind == ast.KindString {
		return true
	}
	// Legacy compatibility with TarsJava .tars files using capitalized `String`
	if ct, ok := t.(*ast.CustomType); ok && ct.Namespace == "" && ct.TypeName_ == "String" {
		return true
	}
	return false
}

func (g *Generator) isByteVector(v *ast.VectorType) bool {
	bt, ok := v.ElementType.(*ast.BuiltinType)
	return ok && bt.Kind == ast.KindByte && !bt.IsUnsigned
}

func (g *Generator) isVoidType(t ast.Type) bool {
	if t == nil {
		return true
	}
	bt, ok := t.(*ast.BuiltinType)
	return ok && bt.Kind == ast.KindVoid
}

func (g *Generator) needsRpcCacheVar(t ast.Type) bool {
	if t == nil || g.isVoidType(t) || g.isStringType(t) || g.isEnum(t) || g.isStringMapType(t) {
		return false
	}
	if vt, ok := t.(*ast.VectorType); ok {
		return !g.isByteVector(vt)
	}
	return g.isCustomType(t) || g.isMapType(t)
}

func (g *Generator) genStreamReadExpr(streamVar string, ns *ast.Namespace, t ast.Type, cacheVar string, tag int, isRequire bool) string {
	if g.isStringType(t) {
		return fmt.Sprintf("%s.readString(%d, %t)", streamVar, tag, isRequire)
	}
	if g.isStringMapType(t) {
		return fmt.Sprintf("%s.readStringMap(%d, %t)", streamVar, tag, isRequire)
	}
	if g.isMapType(t) {
		return fmt.Sprintf("%s.readMap(%s, %d, %t)", streamVar, cacheVar, tag, isRequire)
	}
	if vt, ok := t.(*ast.VectorType); ok {
		if g.isByteVector(vt) {
			return fmt.Sprintf("%s.read((byte[]) null, %d, %t)", streamVar, tag, isRequire)
		}
		return fmt.Sprintf("%s.readArray(%s, %d, %t)", streamVar, cacheVar, tag, isRequire)
	}
	if g.isEnum(t) {
		return fmt.Sprintf("%s.read(0, %d, %t)", streamVar, tag, isRequire)
	}
	if g.isCustomType(t) {
		return fmt.Sprintf("(%s) %s.read(%s, %d, %t)", g.toJavaType(ns, t), streamVar, cacheVar, tag, isRequire)
	}
	if bt, ok := t.(*ast.BuiltinType); ok {
		return fmt.Sprintf("%s.read(%s, %d, %t)", streamVar, g.getBuiltinDefault(bt), tag, isRequire)
	}
	return fmt.Sprintf("(%s) %s.read(%s, %d, %t)", g.toJavaType(ns, t), streamVar, cacheVar, tag, isRequire)
}

func (g *Generator) writeStreamStmt(sb *strings.Builder, streamVar string, expr string, t ast.Type, tag int, indent string) {
	if g.typeCanBeNull(t) {
		sb.WriteString(fmt.Sprintf("%sif (%s != null) {\n", indent, expr))
		sb.WriteString(fmt.Sprintf("%s    %s.write(%s, %d);\n", indent, streamVar, expr, tag))
		sb.WriteString(fmt.Sprintf("%s}\n", indent))
	} else {
		sb.WriteString(fmt.Sprintf("%s%s.write(%s, %d);\n", indent, streamVar, expr, tag))
	}
}

func (g *Generator) primitiveUnboxInfo(t ast.Type) (string, string, bool) {
	if g.isStringType(t) {
		return "", "", false
	}
	if g.isEnum(t) {
		return "intValue", "0", true
	}
	if bt, ok := t.(*ast.BuiltinType); ok {
		switch bt.Kind {
		case ast.KindBool:
			return "booleanValue", "false", true
		case ast.KindByte:
			if bt.IsUnsigned {
				return "shortValue", "(short)0", true
			}
			return "byteValue", "(byte)0", true
		case ast.KindShort:
			return "shortValue", "(short)0", true
		case ast.KindInt:
			return "intValue", "0", true
		case ast.KindLong:
			return "longValue", "0L", true
		case ast.KindFloat:
			return "floatValue", "0F", true
		case ast.KindDouble:
			return "doubleValue", "0D", true
		}
	}
	return "", "", false
}

func opHasOutParams(op *ast.Operation) bool {
	for _, p := range op.Params {
		if p.IsOut {
			return true
		}
	}
	return false
}

func hasParamName(params []*ast.ParamDecl, name string, includeOut bool) bool {
	for _, p := range params {
		if !includeOut && p.IsOut {
			continue
		}
		if p.Name == name {
			return true
		}
	}
	return false
}

func (g *Generator) isEnum(t ast.Type) bool {
	if ct, ok := t.(*ast.CustomType); ok {
		if ct.Namespace != "" {
			return g.enums[ct.Name]
		}
		return g.enums[ct.Name] || g.enums[ct.TypeName_]
	}
	return false
}

func (g *Generator) isCustomType(t ast.Type) bool {
	_, ok := t.(*ast.CustomType)
	return ok
}

func (g *Generator) isMapType(t ast.Type) bool {
	_, ok := t.(*ast.MapType)
	return ok
}

func (g *Generator) isVectorType(t ast.Type) bool {
	_, ok := t.(*ast.VectorType)
	return ok
}

func firstUpStr(str string) string {
	if len(str) == 0 {
		return str
	}
	return strings.ToUpper(str[:1]) + str[1:]
}

func fieldGetter(fieldName string, t ast.Type) string {
	if bt, ok := t.(*ast.BuiltinType); ok && bt.Kind == ast.KindBool {
		if !strings.HasPrefix(fieldName, "is") || len(fieldName) <= 2 {
			return "is" + firstUpStr(fieldName)
		}
		third := fieldName[2:3]
		if strings.ToUpper(third) == third {
			return fieldName
		}
		return "is" + firstUpStr(fieldName)
	}
	return "get" + firstUpStr(fieldName)
}

func fieldSetter(fieldName string, t ast.Type) string {
	if bt, ok := t.(*ast.BuiltinType); ok && bt.Kind == ast.KindBool {
		if !strings.HasPrefix(fieldName, "is") || len(fieldName) <= 2 {
			return "set" + firstUpStr(fieldName)
		}
		third := fieldName[2:3]
		if strings.ToUpper(third) == third {
			return "set" + firstUpStr(fieldName[2:])
		}
		return "set" + firstUpStr(fieldName)
	}
	return "set" + firstUpStr(fieldName)
}
