import ColorPicker, {
  Panel1,
  HueCircular,
  ColorFormatsObject,
} from "reanimated-color-picker";
import React from "react";
import { memoDeep } from "@utils";
import { useLanguage } from "@context/LanguageContext";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { Button, Modal, Portal } from "react-native-paper";

interface NotesTextColorPickerModalProps {
  value: string;
  visible: boolean;
  onDismiss: () => void;
  onPickColor: (pickedColor: ColorFormatsObject) => void;
}

const NotesTextColorPickerModal: React.FC<NotesTextColorPickerModalProps> = ({
  value,
  visible,
  onDismiss,
  onPickColor,
}) => {
  const { styles } = useStylesNotesScreen();
  const { t } = useLanguage();

  return (
    <Portal>
      <Modal
        visible={visible}
        onDismiss={onDismiss}
        contentContainerStyle={styles.textColorPickerModal}
      >
        <ColorPicker
          value={value}
          sliderThickness={20}
          thumbSize={24}
          onCompleteJS={onPickColor}
          style={styles.textColorPicker}
          boundedThumb
        >
          <HueCircular
            containerStyle={styles.textColorPickerHue}
            thumbShape="pill"
          >
            <Panel1 style={styles.textColorPickerPanel} />
          </HueCircular>
        </ColorPicker>

        <Button mode="contained" onPress={onDismiss}>
          {t("colors.selectColor")}
        </Button>
      </Modal>
    </Portal>
  );
};

export default memoDeep(NotesTextColorPickerModal);
