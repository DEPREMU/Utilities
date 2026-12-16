import Button from "@/common/components/Button/screens";
import { Icon, Text } from "react-native-paper";
import { Logger, memoDeep } from "@utils";
import { ScrollView, View } from "react-native";
import { useStylesCalculator } from "@screens/Calculator/styles/useStylesCalculator";
import React, { useEffect, useMemo, useRef, useState } from "react";

const logger = new Logger("CalculatorScreen");

const layout: string[][] = [
  ["c", "d", "(", ")"],
  ["π", "e", "/", "*"],
  ["7", "8", "9", "-"],
  ["4", "5", "6", "+"],
  ["1", "2", "3", "."],
  ["0"],
];

const tokenizeExpression = (expression: string): string[] => {
  const tokens: string[] = [];
  let index = 0;

  while (index < expression.length) {
    const ch = expression[index];

    if (/\s/.test(ch)) {
      index += 1;
      continue;
    }

    if ("+-*/()".includes(ch)) {
      tokens.push(ch);
      index += 1;
      continue;
    }

    if (/\d|\./.test(ch)) {
      let numStr = "";
      let dotCount = 0;

      while (index < expression.length && /[\d.]/.test(expression[index])) {
        if (expression[index] === ".") dotCount += 1;
        numStr += expression[index];
        index += 1;
      }

      if (dotCount > 1 || numStr === ".") {
        throw new Error(`Invalid number token: ${numStr}`);
      }

      tokens.push(numStr);
      continue;
    }

    throw new Error(`Unexpected character in expression: ${ch}`);
  }

  return tokens;
};

const evaluateExpression = (rawInput: string): number => {
  const normalized = rawInput
    .replace(/e/g, `(${Math.E})`)
    .replace(/π/g, `(${Math.PI})`)
    .replace(/,/g, "")
    .replace(/\)\s*\(/g, ")*(")
    .replace(/(\d)\s*\(/g, "$1*(")
    .replace(/\)\s*(\d)/g, ")*$1");

  const tokens = tokenizeExpression(normalized);
  let cursor = 0;

  const peek = (): string | undefined => tokens[cursor];
  const consume = (): string => tokens[cursor++];

  const parseFactor = (): number => {
    const token = peek();
    if (!token) throw new Error("Unexpected end of expression");

    if (token === "+" || token === "-") {
      consume();
      const value = parseFactor();
      return token === "-" ? -value : value;
    }

    if (token === "(") {
      consume();
      const value = parseExpression();
      if (consume() !== ")") {
        throw new Error("Missing closing parenthesis");
      }
      return value;
    }

    if (/^\d*\.?\d+$/.test(token)) {
      consume();
      return Number(token);
    }

    throw new Error(`Unexpected token: ${token}`);
  };

  const parseTerm = (): number => {
    let left = parseFactor();

    while (peek() === "*" || peek() === "/") {
      const operator = consume();
      const right = parseFactor();
      left = operator === "*" ? left * right : left / right;
    }

    return left;
  };

  const parseExpression = (): number => {
    let left = parseTerm();

    while (peek() === "+" || peek() === "-") {
      const operator = consume();
      const right = parseTerm();
      left = operator === "+" ? left + right : left - right;
    }

    return left;
  };

  const result = parseExpression();
  if (cursor !== tokens.length) {
    throw new Error(`Unexpected trailing token: ${tokens[cursor]}`);
  }

  return result;
};

const Calculator: React.FC = () => {
  const { styles } = useStylesCalculator();

  const [input, setInput] = useState<string>("");
  const [result, setResult] = useState<string>("");

  const handlePressInputRef = useRef((char: string) => {
    if (char === "c") return setInput("");
    if (char === "d") return setInput((prev) => prev.slice(0, -1));
    setInput((prev) => prev + char);
  });

  const renderButtons = useMemo(
    () =>
      layout.map((row, rowIndex) => (
        <View key={rowIndex} style={[styles.row]}>
          {row.map((char) => (
            <Button
              key={char}
              label={["d", "c"].includes(char) ? "" : char}
              replaceStyles={{
                button: styles.buttonInput,
                textButton: styles.h3,
              }}
              touchableOpacity
              handlePress={() => handlePressInputRef.current(char)}
            >
              {char === "d" ? (
                <Icon source="backspace-outline" size={20} />
              ) : char === "c" ? (
                <Icon source="delete" size={20} />
              ) : null}
            </Button>
          ))}
        </View>
      )),
    [styles],
  );

  useEffect(() => {
    if (!input || input.trim().length === 0) return setResult("0");

    try {
      const value = evaluateExpression(input);
      if (!isFinite(value)) setResult("Error");
      else setResult(value.toString());
    } catch (error) {
      logger.error(error);
      setResult("Error");
    }
  }, [input]);

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <ScrollView
          style={styles.scrollViewContainer}
          contentContainerStyle={styles.scrollViewContentContainer}
        >
          <Text style={styles.input}>{input}</Text>
        </ScrollView>

        <Text style={styles.result}>{result}</Text>
      </View>

      <View style={styles.inputsCalculator}>{renderButtons}</View>
    </View>
  );
};

export default memoDeep(Calculator);
