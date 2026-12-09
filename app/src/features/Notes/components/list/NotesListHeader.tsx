import Animated, {
  FadeInUp,
  FadeOutUp,
  FadeInDown,
} from "react-native-reanimated";
import React from "react";
import { NotesFolder } from "@types";
import { useLanguage } from "@context/LanguageContext";
import { ALL_FOLDER_ID } from "@screens/Notes/domain/models";
import useStylesNotesScreen from "@screens/Notes/styles/useStylesNotesScreen";
import { memoDeep, REPLACERS } from "@utils";
import { Icon, Text, TextInput } from "react-native-paper";
import { Pressable, ScrollView, View } from "react-native";

interface NotesListHeaderProps {
  query: string;
  folders: NotesFolder[];
  showSearch: boolean;
  isSyncing?: boolean;
  syncEnabled?: boolean;
  selectedFolderId: string;
  isShowingHiddenNotes: boolean;
  onSyncPress?: () => void;
  onChangeQuery: (query: string) => void;
  onSelectFolder: (folderId: string) => void;
  onToggleSearch: () => void;
  onOpenUnlockModal: () => void;
  onExitHiddenNotes: () => void;
  onOpenCreateFolder: () => void;
}

const NotesListHeader: React.FC<NotesListHeaderProps> = ({
  query,
  folders,
  isSyncing,
  showSearch,
  syncEnabled,
  selectedFolderId,
  isShowingHiddenNotes,
  onSyncPress,
  onChangeQuery,
  onSelectFolder,
  onToggleSearch,
  onOpenUnlockModal,
  onExitHiddenNotes,
  onOpenCreateFolder,
}) => {
  const { styles, colors } = useStylesNotesScreen();
  const { t } = useLanguage();

  return (
    <Animated.View
      style={styles.headerArea}
      entering={FadeInDown.duration(200).delay(40)}
    >
      <View style={styles.notesHeaderTopRow}>
        <Text style={styles.notesScreenTitle}>{t("notes.title")}</Text>
        <View style={styles.notesHeaderTopActions}>
          {isShowingHiddenNotes ? (
            <Pressable
              style={styles.headerIconButton}
              onPress={onExitHiddenNotes}
            >
              <Icon source="arrow-left" size={20} color={colors.text} />
            </Pressable>
          ) : (
            <>
              {syncEnabled && onSyncPress ? (
                <Pressable
                  disabled={isSyncing}
                  style={styles.headerIconButton}
                  onPress={onSyncPress}
                >
                  <Icon
                    source={isSyncing ? "sync" : "cloud-sync-outline"}
                    size={20}
                    color={isSyncing ? colors.primary : colors.text}
                  />
                </Pressable>
              ) : null}
              {REPLACERS.isWeb ? (
                <Pressable
                  style={styles.headerIconButton}
                  onPress={onOpenUnlockModal}
                >
                  <Icon source="lock-outline" size={20} color={colors.text} />
                </Pressable>
              ) : null}
              <Pressable
                style={styles.headerIconButton}
                onPress={onToggleSearch}
              >
                <Icon source="magnify" size={20} color={colors.text} />
              </Pressable>
            </>
          )}
        </View>
      </View>

      {showSearch && !isShowingHiddenNotes && (
        <Animated.View
          entering={FadeInUp.duration(180)}
          exiting={FadeOutUp.duration(140)}
        >
          <TextInput
            mode="outlined"
            left={<TextInput.Icon icon="magnify" />}
            value={query}
            style={styles.searchInput}
            placeholder={t("labels.search")}
            onChangeText={onChangeQuery}
          />
        </Animated.View>
      )}

      {!isShowingHiddenNotes && (
        <ScrollView horizontal showsHorizontalScrollIndicator={false}>
          <View style={styles.folderRow}>
            <Pressable
              style={[
                styles.folderChip,
                selectedFolderId === ALL_FOLDER_ID
                  ? styles.folderChipActive
                  : null,
              ]}
              onPress={() => onSelectFolder(ALL_FOLDER_ID)}
            >
              <Text style={styles.folderChipText}>{t("notes.allFolder")}</Text>
            </Pressable>
            {folders.map((folder) => (
              <Pressable
                key={folder.id}
                style={[
                  styles.folderChip,
                  selectedFolderId === folder.id
                    ? styles.folderChipActive
                    : null,
                ]}
                onPress={() => onSelectFolder(folder.id)}
              >
                <Text style={styles.folderChipText}>{folder.name}</Text>
              </Pressable>
            ))}
            <Pressable
              style={styles.folderChipAdd}
              onPress={onOpenCreateFolder}
            >
              <Icon source="folder-plus" size={20} color={colors.text} />
            </Pressable>
          </View>
        </ScrollView>
      )}
    </Animated.View>
  );
};

export default memoDeep(NotesListHeader);
